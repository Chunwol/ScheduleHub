package com.moa.schedulehub.core.llm

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference

/**
 * GPU 로 돌릴지 CPU 로 돌릴지 정한다.
 *
 * 실기기에서는 GPU 가 훨씬 빠르지만 **아무 데서나 켜면 안 된다.**
 * 지원하지 않는 환경에서 GPU 를 요청하면 예외가 아니라 네이티브 크래시가 난다.
 * 에뮬레이터에서 실제로 이렇게 죽었다.
 *
 *     third_party/ml_drift/cl/opencl_wrapper.cc:160
 *     Fatal signal 11 (SIGSEGV) ... >>> com.moa.schedulehub <<<
 *
 * `try/catch` 로는 못 막는다. 프로세스가 통째로 사라지기 때문이다.
 * 그래서 **시도하기 전에 표시를 남기고**, 다음 실행 때 그 표시가 그대로 있으면
 * 지난번에 죽은 것으로 보고 그 뒤로는 CPU 만 쓴다.
 */
internal class LlmBackendPolicy(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 에뮬레이터에는 쓸 만한 OpenCL 이 없다. 아예 시도하지 않는다 */
    private val isEmulator: Boolean
        get() = Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.contains("emulator")

    fun choose(): LlmInference.Backend {
        if (isEmulator) {
            Log.i(TAG, "에뮬레이터라 CPU 로 돈다")
            return LlmInference.Backend.CPU
        }
        if (prefs.getBoolean(KEY_GPU_BROKEN, false)) {
            Log.i(TAG, "지난번 GPU 시도가 죽어서 CPU 로 돈다")
            return LlmInference.Backend.CPU
        }
        if (prefs.getBoolean(KEY_TRYING_GPU, false)) {
            // 표시가 남아 있다 = 지난 실행에서 GPU 를 켜다가 죽었다
            Log.w(TAG, "지난 GPU 시도가 끝을 못 봤다. 앞으로 CPU 만 쓴다")
            prefs.edit().putBoolean(KEY_GPU_BROKEN, true).remove(KEY_TRYING_GPU).commit()
            return LlmInference.Backend.CPU
        }
        return LlmInference.Backend.GPU
    }

    /** GPU 를 켜기 직전에 부른다. 바로 디스크에 써야 죽어도 표시가 남는다 */
    fun markAttempt(backend: LlmInference.Backend) {
        if (backend != LlmInference.Backend.GPU) return
        prefs.edit().putBoolean(KEY_TRYING_GPU, true).commit()
    }

    /** 무사히 올라왔을 때 부른다 */
    fun markSuccess(backend: LlmInference.Backend) {
        if (backend != LlmInference.Backend.GPU) return
        prefs.edit().remove(KEY_TRYING_GPU).apply()
    }

    private companion object {
        const val TAG = "LlmBackendPolicy"
        const val PREFS = "llm_backend"
        const val KEY_TRYING_GPU = "trying_gpu"
        const val KEY_GPU_BROKEN = "gpu_broken"
    }
}
