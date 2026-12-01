package com.moa.schedulehub.core.llm

import android.content.Context
import android.util.Log
import com.moa.schedulehub.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LlmModelManager internal constructor(
    private val dir: File,
    val model: LlmModel,

    private val openBundled: () -> InputStream?,

    private val expectedBytes: Long = model.expectedBytes,
) {

    constructor(context: Context, model: LlmModel = LlmModel.DEFAULT) : this(
        dir = File(context.filesDir, "models"),
        model = model,
        openBundled = assetOpener(context, model),
    )

    sealed interface State {

        data object Unknown : State

        data class Installing(val percent: Int) : State

        data object Ready : State

        data object NotBundled : State

        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unknown)

    val state: StateFlow<State> = _state.asStateFlow()

    val modelFile: File get() = File(dir, model.fileName)

    private val lock: Mutex get() = lockFor(modelFile)

    fun isReady(): Boolean = modelFile.exists() && modelFile.length() == expectedBytes

    fun status(): String = when (val s = _state.value) {
        State.Ready -> "${model.displayName} 준비됨 (${model.approxSizeMb}MB, 앱에 포함)"
        is State.Installing -> "${model.displayName} 설치 중 ${s.percent}%"
        State.NotBundled -> "이 설치 파일에는 AI 모델이 들어 있지 않습니다. 규칙 기반 인식만 씁니다"
        is State.Failed -> "${model.displayName} 설치 실패: ${s.message}"
        State.Unknown -> if (isReady()) "${model.displayName} 준비됨" else "${model.displayName} 확인 중"
    }

    suspend fun installBundled(onProgress: (Int) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (isReady()) {
                _state.value = State.Ready
                return@withContext Result.success(modelFile)
            }

            if (modelFile.exists()) modelFile.delete()

            val input = openBundled()

            if (input == null) {
                _state.value = State.NotBundled
                return@withContext Result.failure(IllegalStateException("APK 에 모델이 없습니다"))
            }

            _state.value = State.Installing(0)
            try {
                val file = ModelFileCopier.copyVerified(input, modelFile, expectedBytes) { percent ->
                    _state.value = State.Installing(percent)
                    onProgress(percent)
                }
                _state.value = State.Ready
                Log.i(TAG, "모델 설치 완료: ${file.absolutePath}")
                Result.success(file)
            } catch (e: CancellationException) {
                _state.value = State.Unknown
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "모델 설치 실패: ${e.message}")
                _state.value = State.Failed(e.message ?: "알 수 없는 오류")
                Result.failure(e)
            }
        }
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        lock.withLock {
            modelFile.delete()
            File(dir, "${model.fileName}.part").delete()
            _state.value = State.Unknown
        }
    }

    private companion object {
        const val TAG = "LlmModelManager"

        val locks = HashMap<String, Mutex>()

        @Synchronized
        fun lockFor(file: File): Mutex = locks.getOrPut(file.absolutePath) { Mutex() }

        fun assetOpener(context: Context, model: LlmModel): () -> InputStream? = {
            try {
                context.assets.open(model.assetPath)
            } catch (e: java.io.IOException) {
                Log.w(TAG, "APK 안에 모델이 없음: ${model.assetPath}")
                null
            }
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
        expectedBytes = 554_661_243L,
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

internal object ModelFileCopier {

    const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024

    class NotEnoughSpaceException(val neededBytes: Long, val availableBytes: Long) :
        IOException("저장 공간이 부족합니다 (필요 ${neededBytes / MB}MB, 남은 공간 ${availableBytes / MB}MB)")

    class SizeMismatchException(val expected: Long, val actual: Long) :
        IOException("모델 파일 크기가 맞지 않습니다 (예상 $expected, 실제 $actual)")

    suspend fun copyVerified(
        input: InputStream,
        target: File,
        expectedBytes: Long,
        availableBytes: Long? = null,
        onProgress: (Int) -> Unit = {},
    ): File {

        val parent = target.absoluteFile.parentFile
        parent?.mkdirs()
        val available = availableBytes ?: parent?.usableSpace ?: Long.MAX_VALUE
        val needed = expectedBytes + SPACE_MARGIN_BYTES
        if (available < needed) {
            input.close()
            throw NotEnoughSpaceException(needed, available)
        }

        val part = File(parent, "${target.name}.part")
        part.delete()

        try {
            var written = 0L
            var lastPercent = -1
            input.use { source ->
                part.outputStream().use { sink ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        if (expectedBytes > 0) {
                            val percent = (written * 100 / expectedBytes).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (written != expectedBytes) throw SizeMismatchException(expectedBytes, written)

            if (!part.renameTo(target)) {

                target.delete()
                if (!part.renameTo(target)) {

                    if (target.length() == expectedBytes) return target
                    throw IOException("모델 파일을 제자리로 옮기지 못했습니다")
                }
            }
            return target
        } catch (e: Throwable) {

            part.delete()
            throw e
        }
    }

    private const val BUFFER_SIZE = 1 shl 20
    private const val MB = 1024L * 1024
}
