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
import java.io.InputStream

/**
 * 온디바이스 모델 파일을 준비한다.
 *
 * 모델은 APK 안에 들어 있다. 그런데 MediaPipe 는 **실제 파일 경로**만 받고
 * APK 안의 파일을 직접 열지 못한다(`setModelPath(String)` 하나뿐인 것을 라이브러리에서 확인했다).
 * 그래서 처음 켰을 때 한 번 앱 전용 저장소로 복사해 두고, 그 뒤로는 그 파일을 쓴다.
 *
 * - 복사는 앱 시작 직후 뒤에서 한다. 끝나기 전에 포스터를 넣으면 정규식 결과만 나오고 앱은 그대로 돈다.
 * - APK 에서 압축하지 않고 넣었으므로(`noCompress += "task"`) 복사는 파일 읽기 속도만큼만 걸린다.
 * - 저장 공간은 APK 안의 원본 + 복사본으로 두 배가 든다. MediaPipe 가 경로만 받는 이상 피할 수 없다.
 */
class LlmModelManager internal constructor(
    private val dir: File,
    val model: LlmModel,
    /** APK 안의 모델을 여는 방법. 없으면 null */
    private val openBundled: () -> InputStream?,
    /** 테스트에서 수백 MB 를 쓰지 않도록 바꿔 넣을 수 있게 둔다 */
    private val expectedBytes: Long = model.expectedBytes,
) {

    constructor(context: Context, model: LlmModel = LlmModel.DEFAULT) : this(
        dir = File(context.filesDir, "models"),
        model = model,
        openBundled = assetOpener(context, model),
    )

    sealed interface State {
        /** 아직 확인 전 */
        data object Unknown : State

        /** 복사 중 */
        data class Installing(val percent: Int) : State

        data object Ready : State

        /** 이 APK 에 모델이 들어 있지 않다 (모델 없이 빌드한 경우) */
        data object NotBundled : State

        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unknown)

    /** 화면이 설치 진행 상황을 보여 줄 때 쓴다 */
    val state: StateFlow<State> = _state.asStateFlow()

    val modelFile: File get() = File(dir, model.fileName)

    /**
     * 설치 잠금. **인스턴스가 아니라 파일 기준**으로 잡는다.
     *
     * 예전에는 인스턴스마다 잠금을 따로 뒀는데, 앱 본체와 계측 테스트가 각자
     * [LlmModelManager] 를 만들어 동시에 설치를 시작한 적이 있다. 둘 다 같은 `.part` 에 쓰고
     * 먼저 끝난 쪽이 제 이름으로 바꾼 뒤, 늦게 끝난 쪽이 그 파일을 지워 버려
     * **모델이 통째로 사라졌다.** 그때 앱은 조용히 규칙 기반 결과만 내놨다.
     */
    private val lock: Mutex get() = lockFor(modelFile)

    /** 파일이 있고 크기가 정확히 맞아야 준비된 것으로 본다. 반쯤 쓴 파일을 열면 네이티브에서 죽을 수 있다 */
    fun isReady(): Boolean = modelFile.exists() && modelFile.length() == expectedBytes

    fun status(): String = when (val s = _state.value) {
        State.Ready -> "${model.displayName} 준비됨 (${model.approxSizeMb}MB, 앱에 포함)"
        is State.Installing -> "${model.displayName} 설치 중 ${s.percent}%"
        State.NotBundled -> "이 설치 파일에는 AI 모델이 들어 있지 않습니다. 규칙 기반 인식만 씁니다"
        is State.Failed -> "${model.displayName} 설치 실패: ${s.message}"
        State.Unknown -> if (isReady()) "${model.displayName} 준비됨" else "${model.displayName} 확인 중"
    }

    /**
     * APK 안의 모델을 앱 저장소로 옮긴다. 이미 준비돼 있으면 바로 끝난다.
     * 여러 곳에서 동시에 불러도 한 번만 복사한다.
     */
    suspend fun installBundled(onProgress: (Int) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (isReady()) {
                _state.value = State.Ready
                return@withContext Result.success(modelFile)
            }
            // 크기가 틀린 옛 파일(깨졌거나 다른 버전)은 지우고 새로 넣는다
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

    /** 복사본을 지운다. 다음 실행 때 APK 에서 다시 설치된다 */
    suspend fun reset() = withContext(Dispatchers.IO) {
        lock.withLock {
            modelFile.delete()
            File(dir, "${model.fileName}.part").delete()
            _state.value = State.Unknown
        }
    }

    private companion object {
        const val TAG = "LlmModelManager"

        /** 모델 파일 경로마다 잠금 하나. 프로세스 안에서 같은 파일을 두 번 설치하지 않게 한다 */
        val locks = HashMap<String, Mutex>()

        @Synchronized
        fun lockFor(file: File): Mutex = locks.getOrPut(file.absolutePath) { Mutex() }

        /** 모델 없이 빌드한 APK 면 파일이 없다. 그때는 null 을 돌려 NotBundled 로 알린다 */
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
