package com.moa.schedulehub.core.llm

import android.content.Context
import android.util.Log
import com.moa.schedulehub.BuildConfig
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

enum class ModelOrigin { IMPORTED, BUNDLED }

class LlmModelManager internal constructor(
    private val dir: File,
    val model: LlmModel,
    private val openBundled: () -> InputStream?,
    private val fileMetadata: ModelFileMetadata? = null,
    private val expectedBytes: Long = fileMetadata?.expectedBytes ?: model.expectedBytes,
    private val originWriter: ((File, ModelOrigin) -> Unit)? = null,
) {
    constructor(context: Context, model: LlmModel = LlmModel.DEFAULT) : this(
        dir = File(context.filesDir, "models"),
        model = model,
        openBundled = assetOpener(context, model),
        fileMetadata = metadataProvider(context).metadata(model.fileName),
    )

    sealed interface State {
        data object Unknown : State
        data class Installing(val percent: Int) : State
        data object Committing : State
        data class Ready(val origin: ModelOrigin) : State
        data object NotBundled : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unknown)
    val state: StateFlow<State> = _state.asStateFlow()

    val modelFile: File get() = File(dir, model.fileName)
    private val originFile: File get() = File(dir, "${model.fileName}.origin")
    private val transactionFile: File get() = File(dir, "${model.fileName}.install.transaction")
    private val transactionTempFile: File get() = File(dir, "${model.fileName}.install.transaction.part")
    private val committedFile: File get() = File(dir, "${model.fileName}.install.committed")
    private val lock: Mutex get() = lockFor(modelFile)

    @Volatile
    private var verifiedStamp: FileStamp? = null

    fun isReady(): Boolean {
        val file = modelFile
        if (!file.isFile || expectedBytes <= 0 || file.length() != expectedBytes) return false
        val stamp = FileStamp(file.length(), file.lastModified())
        if (verifiedStamp == stamp) return true
        val expectedHash = fileMetadata?.sha256
        val valid = if (expectedHash == null) true else runCatching { sha256(file) == expectedHash }.getOrDefault(false)
        if (valid) verifiedStamp = stamp
        return valid
    }

    fun status(): String = when (val current = _state.value) {
        is State.Ready -> "${model.displayName} 준비됨 (${expectedBytes / (1024 * 1024)}MB)"
        is State.Installing -> "${model.displayName} 준비 중 ${current.percent}%"
        State.Committing -> "${model.displayName} 적용 중"
        State.NotBundled -> "이 설치 파일에는 AI 모델이 없습니다. 모델을 가져오거나 규칙 기반 인식을 사용할 수 있습니다"
        is State.Failed -> "${model.displayName} 준비 실패: ${current.message}"
        State.Unknown -> if (isReady()) "${model.displayName} 준비됨" else "${model.displayName} 확인 중"
    }

    suspend fun importUserModel(
        input: InputStream,
        onProgress: (Int) -> Unit = {},
        onCommitStarted: () -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                recoverInstallTransaction()
                ModelFileCopier.recover(modelFile, fileMetadata)
                val metadata = fileMetadata ?: run {
                    runCatching { input.close() }
                    return@withLock Result.failure(IllegalStateException("모델 검증 정보를 찾을 수 없습니다"))
                }
                _state.value = State.Installing(0)
                val result = ModelFileCopier.copyVerified(
                    input = input,
                    target = modelFile,
                    metadata = metadata,
                    onProgress = { percent ->
                        _state.value = State.Installing(percent)
                        onProgress(percent)
                    },
                    beforeActivate = { beginTransaction(ModelOrigin.IMPORTED) },
                    onCommitStarted = {
                        _state.value = State.Committing
                        onCommitStarted()
                    },
                    afterActivateBeforeCleanup = {
                        verifiedStamp = null
                        check(isReady()) { "가져온 모델 확인에 실패했습니다" }
                        persistOrigin(ModelOrigin.IMPORTED)
                        writeCommittedMarker(ModelOrigin.IMPORTED)
                    },
                )
                finishCommittedTransaction()
                check(isReady()) { "가져온 모델 확인에 실패했습니다" }
                _state.value = State.Ready(ModelOrigin.IMPORTED)
                Result.success(result)
            } catch (cancel: CancellationException) {
                recoverAfterFailedTransaction()
                _state.value = if (isReady()) State.Ready(readOrigin()) else State.Unknown
                throw cancel
            } catch (error: Exception) {
                recoverAfterFailedTransaction()
                Log.w(TAG, "모델 가져오기 실패: ${error.message}")
                _state.value = if (isReady()) State.Ready(readOrigin()) else State.Failed(error.message ?: "알 수 없는 오류")
                Result.failure(error)
            }
        }
    }

    suspend fun verifyOrInstallAtStartup(onProgress: (Int) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                recoverInstallTransaction()
                ModelFileCopier.recover(modelFile, fileMetadata)
                verifiedStamp = null
                if (isReady()) {
                    val origin = readOrigin()
                    _state.value = State.Ready(origin)
                    return@withLock Result.success(modelFile)
                }

                val input = openBundled()
                if (input == null) {
                    _state.value = State.NotBundled
                    return@withLock Result.failure(IllegalStateException("APK 에 모델이 없습니다"))
                }
                val metadata = fileMetadata ?: run {
                    input.close()
                    _state.value = State.Failed("모델 검증 정보를 찾을 수 없습니다")
                    return@withLock Result.failure(IllegalStateException("모델 검증 정보를 찾을 수 없습니다"))
                }
                _state.value = State.Installing(0)
                val result = ModelFileCopier.copyVerified(
                    input = input,
                    target = modelFile,
                    metadata = metadata,
                    onProgress = { percent ->
                        _state.value = State.Installing(percent)
                        onProgress(percent)
                    },
                    beforeActivate = { beginTransaction(ModelOrigin.BUNDLED) },
                    afterActivateBeforeCleanup = {
                        verifiedStamp = null
                        check(isReady()) { "설치한 모델 확인에 실패했습니다" }
                        persistOrigin(ModelOrigin.BUNDLED)
                        writeCommittedMarker(ModelOrigin.BUNDLED)
                    },
                )
                finishCommittedTransaction()
                check(isReady()) { "설치한 모델 확인에 실패했습니다" }
                _state.value = State.Ready(ModelOrigin.BUNDLED)
                Result.success(result)
            } catch (cancel: CancellationException) {
                recoverAfterFailedTransaction()
                _state.value = if (isReady()) State.Ready(readOrigin()) else State.Unknown
                throw cancel
            } catch (error: Exception) {
                recoverAfterFailedTransaction()
                Log.w(TAG, "모델 시작 확인 실패: ${error.message}")
                _state.value = if (isReady()) State.Ready(readOrigin()) else State.Failed(error.message ?: "알 수 없는 오류")
                Result.failure(error)
            }
        }
    }

    suspend fun installBundled(onProgress: (Int) -> Unit = {}): Result<File> = verifyOrInstallAtStartup(onProgress)

    suspend fun deleteImportedModel(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!isReady() || readOrigin() != ModelOrigin.IMPORTED) return@withLock false
            if (!modelFile.delete()) return@withLock false
            originFile.delete()
            verifiedStamp = null
            _state.value = State.NotBundled
            true
        }
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        lock.withLock {
            modelFile.delete()
            originFile.delete()
            ModelFileCopier.recover(modelFile, fileMetadata)
            verifiedStamp = null
            _state.value = State.Unknown
        }
    }

    private fun readOrigin(): ModelOrigin = runCatching {
        ModelOrigin.valueOf(originFile.readText().trim())
    }.getOrDefault(ModelOrigin.BUNDLED)

    private fun writeOrigin(origin: ModelOrigin) {
        dir.mkdirs()
        val part = File(dir, "${model.fileName}.origin.part")
        FileOutputStream(part).use { output ->
            output.write(origin.name.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        replaceOriginWithBackup(part)
    }

    private fun replaceOriginWithBackup(part: File) {
        val backup = File(dir, "${model.fileName}.origin.backup")
        val hadOrigin = originFile.exists()
        if (hadOrigin && !backup.exists() && !originFile.renameTo(backup)) {
            throw IllegalStateException("기존 모델 출처를 임시 보관하지 못했습니다")
        }
        try {
            if (!part.renameTo(originFile)) throw IllegalStateException("모델 출처를 저장하지 못했습니다")
        } catch (error: Exception) {
            originFile.delete()
            if (backup.exists() && !backup.renameTo(originFile)) {
                throw IllegalStateException("이전 모델 출처를 복원하지 못했습니다", error)
            }
            throw error
        }
    }

    private fun persistOrigin(origin: ModelOrigin) {
        val file = originFile
        if (originWriter != null) originWriter.invoke(file, origin) else writeOrigin(origin)
    }

    private fun beginTransaction(origin: ModelOrigin) {
        dir.mkdirs()
        check(!transactionFile.exists() && !committedFile.exists()) { "이전 모델 교체 기록을 먼저 복구해야 합니다" }
        transactionTempFile.delete()
        FileOutputStream(transactionTempFile).use { output ->
            output.write("APPLYING|${origin.name}|${modelFile.exists()}|${originFile.exists()}".toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (!transactionTempFile.renameTo(transactionFile)) {
            transactionTempFile.delete()
            throw IllegalStateException("모델 교체 기록을 저장하지 못했습니다")
        }
    }

    private fun writeCommittedMarker(origin: ModelOrigin) {
        val temp = File(dir, "${model.fileName}.install.committed.part")
        temp.delete()
        FileOutputStream(temp).use { output ->
            output.write(origin.name.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (!temp.renameTo(committedFile)) {
            temp.delete()
            throw IllegalStateException("모델 교체 완료 기록을 저장하지 못했습니다")
        }
    }

    private fun finishCommittedTransaction(): Boolean {
        val cleanupFiles = listOf(
            File(dir, "${model.fileName}.backup"),
            File(dir, "${model.fileName}.origin.backup"),
            File(dir, "${model.fileName}.part"),
            transactionTempFile,
            File(dir, "${model.fileName}.install.committed.part"),
        )
        if (cleanupFiles.any { !deleteIfExists(it) }) return false
        if (!deleteIfExists(transactionFile)) return false
        return deleteIfExists(committedFile)
    }

    private fun deleteIfExists(file: File): Boolean = !file.exists() || file.delete()

    private fun writeRollbackTransaction() {
        transactionTempFile.delete()
        FileOutputStream(transactionTempFile).use { output ->
            output.write(
                "ROLLING_BACK|${ModelOrigin.BUNDLED.name}|${modelFile.exists() || File(dir, "${model.fileName}.backup").exists()}|${originFile.exists() || File(dir, "${model.fileName}.origin.backup").exists()}"
                    .toByteArray(Charsets.UTF_8),
            )
            output.fd.sync()
        }
        if (transactionFile.exists() && !transactionFile.delete()) {
            transactionTempFile.delete()
            throw IllegalStateException("이전 모델 복구 기록을 갱신하지 못했습니다")
        }
        if (!transactionTempFile.renameTo(transactionFile)) {
            transactionTempFile.delete()
            throw IllegalStateException("이전 모델 복구 기록을 저장하지 못했습니다")
        }
    }

    private fun recoverAfterFailedTransaction() {
        runCatching { recoverInstallTransaction() }
            .onFailure { Log.e(TAG, "모델 교체 복구를 다음 시작으로 미룸", it) }
    }

    private fun recoverInstallTransaction() {
        if (!transactionFile.exists()) {
            val committed = runCatching { ModelOrigin.valueOf(committedFile.readText().trim()) }.getOrNull()
            if (committed != null) {
                check(finishCommittedTransaction()) { "완료된 모델 교체의 임시 파일을 정리하지 못했습니다" }
                return
            }
            val backup = File(dir, "${model.fileName}.backup")
            val originBackup = File(dir, "${model.fileName}.origin.backup")
            if (backup.exists() && !isFileValid(backup) && isFileValid(modelFile)) {
                check(deleteIfExists(backup)) { "손상된 모델 백업을 삭제하지 못했습니다" }
            }
            if ((backup.exists() && isFileValid(backup)) || originBackup.exists()) {
                writeRollbackTransaction()
                recoverInstallTransaction()
                return
            }
            check(deleteIfExists(committedFile)) { "잘못된 완료 기록을 삭제하지 못했습니다" }
            check(deleteIfExists(transactionTempFile)) { "임시 교체 기록을 삭제하지 못했습니다" }
            check(deleteIfExists(File(dir, "${model.fileName}.install.committed.part"))) {
                "임시 완료 기록을 삭제하지 못했습니다"
            }
            return
        }
        val backup = File(dir, "${model.fileName}.backup")
        val part = File(dir, "${model.fileName}.part")
        val originBackup = File(dir, "${model.fileName}.origin.backup")
        val fields = runCatching { transactionFile.readText().split('|') }.getOrDefault(emptyList())
        val phase = fields.getOrNull(0)
        var hadModel = fields.getOrNull(2).toBoolean()
        var hadOrigin = fields.getOrNull(3).toBoolean()
        val committed = runCatching { ModelOrigin.valueOf(committedFile.readText().trim()) }.getOrNull()
        if (committed != null) {
            check(finishCommittedTransaction()) { "완료된 모델 교체의 임시 파일을 정리하지 못했습니다" }
            return
        }
        val rollbackValid = phase in setOf("APPLYING", "ROLLING_BACK") && fields.getOrNull(1)?.let {
            runCatching { ModelOrigin.valueOf(it) }.getOrNull()
        } != null && fields.size == 4
        if (!rollbackValid) {
            hadModel = isFileValid(modelFile) || isFileValid(backup)
            hadOrigin = originFile.exists() || originBackup.exists()
            writeRollbackTransaction()
        }
        check(deleteIfExists(part)) { "임시 모델을 삭제하지 못했습니다" }
        if (backup.exists()) {
            if (isFileValid(backup)) {
                check(deleteIfExists(modelFile)) { "새 모델을 제거하지 못했습니다" }
                if (!backup.renameTo(modelFile)) throw IllegalStateException("이전 모델을 복원하지 못했습니다")
            }
        } else if (!hadModel) {
            check(deleteIfExists(modelFile)) { "중단된 모델을 삭제하지 못했습니다" }
        }
        if (originBackup.exists()) {
            check(deleteIfExists(originFile)) { "새 모델 출처를 제거하지 못했습니다" }
            if (!originBackup.renameTo(originFile)) throw IllegalStateException("이전 모델 출처를 복원하지 못했습니다")
        } else if (!hadOrigin) {
            check(deleteIfExists(originFile)) { "중단된 모델 출처를 삭제하지 못했습니다" }
        }
        check(deleteIfExists(committedFile)) { "완료 기록을 삭제하지 못했습니다" }
        check(deleteIfExists(File(dir, "${model.fileName}.install.committed.part"))) { "임시 완료 기록을 삭제하지 못했습니다" }
        check(deleteIfExists(transactionTempFile)) { "임시 교체 기록을 삭제하지 못했습니다" }
        check(deleteIfExists(transactionFile)) { "교체 기록을 삭제하지 못했습니다" }
    }

    private fun isFileValid(file: File): Boolean {
        if (file.length() != expectedBytes) return false
        val hash = fileMetadata?.sha256 ?: return true
        return runCatching { sha256(file) == hash }.getOrDefault(false)
    }

    private data class FileStamp(val length: Long, val modified: Long)

    private companion object {
        const val TAG = "LlmModelManager"
        val locks = HashMap<String, Mutex>()

        @Synchronized
        fun lockFor(file: File): Mutex = locks.getOrPut(file.absolutePath) { Mutex() }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).buffered().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun assetOpener(context: Context, model: LlmModel): () -> InputStream? = {
            try {
                context.assets.open(model.assetPath)
            } catch (error: java.io.IOException) {
                Log.w(TAG, "APK 안에 모델이 없음: ${model.assetPath}")
                null
            }
        }

        fun metadataProvider(context: Context): ModelMetadataProvider = try {
            context.assets.open("model-assets.json").bufferedReader().use { reader ->
                ModelAssetMetadata.parse(reader.readText())
            }
        } catch (error: Exception) {
            Log.e(TAG, "모델 메타데이터를 읽지 못함", error)
            ModelMetadataProvider { null }
        }
    }
}

enum class LlmModel(
    val displayName: String,
    val fileName: String,
    val expectedBytes: Long,
) {

    GEMMA3_270M(
        displayName = "Gemma 3 270M (q8)",
        fileName = "gemma3-270m-it-q8.task",
        expectedBytes = 303_950_933L,
    ),

    GEMMA3_1B(
        displayName = "Gemma 3 1B (int4)",
        fileName = "gemma3-1b-it-int4.task",
        expectedBytes = 0L,
    ),

    HYPERCLOVA_1_5B(
        displayName = "HyperCLOVA X SEED 1.5B (Q4_K_M)",
        fileName = "hyperclovax-seed-1.5b-q4_k_m.gguf",
        expectedBytes = 1_006_572_160L,
    ),
    KANANA_2_1B(
        displayName = "Kanana 1.5 2.1B (Q4_K_M)",
        fileName = "kanana-1.5-2.1b-q4_k_m.gguf",
        expectedBytes = 1_522_796_768L,
    ),
    ;

    val assetPath: String get() = "$ASSET_DIR/$fileName"

    val approxSizeMb: Long get() = expectedBytes / (1024 * 1024)
    val isGguf: Boolean get() = fileName.endsWith(".gguf")

    companion object {
        const val ASSET_DIR = "models"

        val DEFAULT = when(BuildConfig.MODEL_VARIANT) {
            "naver" -> HYPERCLOVA_1_5B
            "kanana" -> KANANA_2_1B
            else -> GEMMA3_1B
        }

        val LICENSE_NOTICE: String get() = if (BuildConfig.MODEL_VARIANT == "kanana")
            "Kanana 1.5 2.1B · Kakao\nApache License 2.0\nDevQuasar Q4_K_M 양자화본 · 원문 LICENSE 및 변경 고지는 APK의 licenses/에 포함되어 있습니다."
        else if (BuildConfig.MODEL_VARIANT == "naver")
            "Powered by HyperCLOVA X\n내부 모델 비교용 · 공개 배포 금지\n" +
                "HyperCLOVA X SEED Model License Agreement 적용. NAVER 유사·경쟁 서비스 관련 별도 허가 여부 확인이 필요합니다."
        else "Gemma is provided under and subject to the Gemma Terms of Use found at ai.google.dev/gemma/terms"
    }
}

data class ModelFileMetadata(
    val fileName: String,
    val expectedBytes: Long,
    val sha256: String,
)

fun interface ModelMetadataProvider {
    fun metadata(fileName: String): ModelFileMetadata?
}

class ModelAssetMetadata private constructor(
    private val values: Map<String, ModelFileMetadata>,
) : ModelMetadataProvider {
    override fun metadata(fileName: String): ModelFileMetadata? = values[fileName]

    companion object {
        fun parse(json: String): ModelAssetMetadata {
            try {
                val rows = JSONArray(json)
                val entries = LinkedHashMap<String, ModelFileMetadata>(rows.length())
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val path = row.getString("path").trim()
                    require(path.isNotBlank()) { "모델 경로가 비어 있습니다" }
                    if (!path.startsWith(BUNDLED_MODEL_PREFIX)) continue
                    val bytes = row.getLong("bytes")
                    val sha256 = row.getString("sha256").trim().lowercase()
                    require(bytes > 0) { "모델 크기는 양수여야 합니다: $path" }
                    require(sha256.matches(SHA256_PATTERN)) { "SHA-256 형식이 올바르지 않습니다: $path" }

                    val fileName = path.substringAfterLast('/').takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("모델 파일 이름이 비어 있습니다: $path")
                    val metadata = ModelFileMetadata(fileName, bytes, sha256)
                    require(entries.putIfAbsent(fileName, metadata) == null) {
                        "중복 모델 파일 이름입니다: $fileName"
                    }
                }
                return ModelAssetMetadata(entries)
            } catch (error: IllegalArgumentException) {
                throw error
            } catch (error: Exception) {
                throw IllegalArgumentException("모델 메타데이터를 읽을 수 없습니다", error)
            }
        }

        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        private const val BUNDLED_MODEL_PREFIX = "bundled-model/models/"
    }
}

internal object ModelFileCopier {
    const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024

    class NotEnoughSpaceException(val neededBytes: Long, val availableBytes: Long) :
        IOException("저장 공간이 부족합니다 (필요 ${neededBytes / MB}MB, 남은 공간 ${availableBytes / MB}MB)")

    class SizeMismatchException(val expected: Long, val actual: Long) :
        IOException("모델 파일 크기가 맞지 않습니다 (예상 $expected, 실제 $actual)")

    class HashMismatchException : IOException("모델 파일 SHA-256이 맞지 않습니다")

    @OptIn(InternalCoroutinesApi::class)
    suspend fun copyVerified(
        input: InputStream,
        target: File,
        metadata: ModelFileMetadata,
        availableBytes: Long? = null,
        onProgress: (Int) -> Unit = {},
        beforeActivate: () -> Unit = {},
        onCommitStarted: () -> Unit = {},
        afterActivateBeforeCleanup: () -> Unit = {},
    ): File {
        require(metadata.expectedBytes > 0) { "모델 크기는 양수여야 합니다" }
        require(metadata.sha256.matches(Regex("[0-9a-f]{64}"))) { "SHA-256 형식이 올바르지 않습니다" }

        val parent = target.absoluteFile.parentFile
        parent?.mkdirs()
        val available = availableBytes ?: parent?.usableSpace ?: Long.MAX_VALUE
        val needed = metadata.expectedBytes + SPACE_MARGIN_BYTES
        if (available < needed) {
            input.close()
            throw NotEnoughSpaceException(needed, available)
        }

        val part = File(parent, "${target.name}.part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        val cancellationClose = currentCoroutineContext()[Job]?.invokeOnCompletion(
            onCancelling = true,
            invokeImmediately = false,
        ) { cause ->
            if (cause is CancellationException) runCatching { input.close() }
        }
        try {
            var written = 0L
            var lastPercent = -1
            input.use { source ->
                FileOutputStream(part).use { sink ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        if (written + read > metadata.expectedBytes) {
                            throw SizeMismatchException(metadata.expectedBytes, written + read)
                        }
                        sink.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                        val percent = (written * 100 / metadata.expectedBytes).toInt().coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                    sink.fd.sync()
                }
            }
            currentCoroutineContext().ensureActive()
            if (written != metadata.expectedBytes) throw SizeMismatchException(metadata.expectedBytes, written)
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualHash != metadata.sha256) throw HashMismatchException()

            currentCoroutineContext().ensureActive()
            beforeActivate()
            currentCoroutineContext().ensureActive()
            onCommitStarted()
            currentCoroutineContext().ensureActive()
            replaceKeepingBackup(part, target, afterActivateBeforeCleanup)
            return target
        } catch (error: Throwable) {
            part.delete()
            try {
                currentCoroutineContext().ensureActive()
            } catch (cancel: CancellationException) {
                throw cancel
            }
            throw error
        } finally {
            cancellationClose?.dispose()
        }
    }

    fun recover(target: File, metadata: ModelFileMetadata? = null) {
        val part = File(target.parentFile, "${target.name}.part")
        val backup = File(target.parentFile, "${target.name}.backup")
        part.delete()
        if (!backup.exists()) return
        val targetValid = target.exists() && (metadata == null || isValid(target, metadata))
        val backupValid = metadata == null || isValid(backup, metadata)
        if (!targetValid && backup.exists() && (backupValid || !target.exists())) {
            target.delete()
            if (!backup.renameTo(target)) throw IOException("이전 모델을 복원하지 못했습니다")
        } else if (targetValid) {
            backup.delete()
        }
    }

    private fun isValid(file: File, metadata: ModelFileMetadata): Boolean {
        if (file.length() != metadata.expectedBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == metadata.sha256
    }

    private fun replaceKeepingBackup(part: File, target: File, onActivated: () -> Unit) {
        val backup = File(target.parentFile, "${target.name}.backup")
        backup.delete()
        val hadTarget = target.exists()
        if (hadTarget && !target.renameTo(backup)) throw IOException("기존 모델을 임시 보관하지 못했습니다")
        try {
            if (!part.renameTo(target)) throw IOException("검증된 모델을 활성 경로로 옮기지 못했습니다")
            onActivated()
            backup.delete()
        } catch (error: Throwable) {
            if (hadTarget && backup.exists()) {
                target.delete()
                if (!backup.renameTo(target)) {
                    throw IOException("가져오기 실패 후 기존 모델을 복원하지 못했습니다", error)
                }
            } else if (!hadTarget) {
                target.delete()
            }
            throw error
        }
    }

    private const val BUFFER_SIZE = 1 shl 20
    private const val MB = 1024L * 1024
}
