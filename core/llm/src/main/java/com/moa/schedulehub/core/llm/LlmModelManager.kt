package com.moa.schedulehub.core.llm

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

enum class ModelOrigin { IMPORTED, BUNDLED }

/** Manages the validated on-device model file. */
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

    /** Import a user-selected stream. The old active file remains until the new file passes size and SHA checks. */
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

    /** Validate an existing model on startup; only install the bundled copy when no valid file exists. */
    suspend fun verifyOrInstallAtStartup(onProgress: (Int) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                recoverInstallTransaction()
                ModelFileCopier.recover(modelFile, fileMetadata)
                // Startup is the trust boundary: re-hash even if this manager instance saw this
                // file earlier, so same-size/same-timestamp corruption is not accepted.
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

    /** Finish a committed transaction or idempotently roll back an interrupted apply. */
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
