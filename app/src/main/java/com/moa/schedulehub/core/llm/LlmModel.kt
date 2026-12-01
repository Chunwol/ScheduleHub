package com.moa.schedulehub.core.llm

import com.moa.schedulehub.BuildConfig

/**
 * 기기 안에서 돌릴 모델 목록.
 *
 * 모델은 **APK 안에 넣어 배포한다.** 사용자가 따로 받거나 로그인할 일이 없고,
 * 인터넷이 없어도 설치 직후부터 AI 인식이 된다.
 *
 * 파일은 HuggingFace litert-community 저장소의 `.task` 파일이다(MediaPipe 용).
 * 같은 저장소의 `.litertlm` 은 LiteRT-LM 용이고, 칩셋 이름이 붙은 파일은 그 NPU 전용이라 안 쓴다.
 *
 * 크기는 받은 파일에서 직접 확인한 값이다. 설치할 때 이 크기와 다르면 깨진 파일로 보고 쓰지 않는다.
 */
enum class LlmModel(
    val displayName: String,
    val fileName: String,
    val expectedBytes: Long,
) {
    /**
     * 가장 작은 Gemma. 에뮬레이터에서 돌려 보니 한국어를 읽기는 하지만 JSON 형식을 못 지켰고
     * 예시를 주면 예시 값을 그대로 베껴 왔다. 이 작업에는 쓰지 않는다. 비교용으로만 남긴다.
     */
    GEMMA3_270M(
        displayName = "Gemma 3 270M (q8)",
        fileName = "gemma3-270m-it-q8.task",
        expectedBytes = 303_950_933L,
    ),

    /** 현재 MediaPipe 실행용 기본값. 실제 포스터 정확도는 별도 평가하며 단일 사례로 보장하지 않는다. */
    GEMMA3_1B(
        displayName = "Gemma 3 1B (int4)",
        fileName = "gemma3-1b-it-int4.task",
        expectedBytes = 554_661_243L,
    ),
    /** 공개 배포용 확정 모델이 아니다. 별도 내부 테스트 APK에서만 선택한다. */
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

    /** APK 안에서의 위치. 빌드 설정이 bundled-model/ 을 assets 로 붙인다 */
    val assetPath: String get() = "$ASSET_DIR/$fileName"

    val approxSizeMb: Long get() = expectedBytes / (1024 * 1024)
    val isGguf: Boolean get() = fileName.endsWith(".gguf")

    companion object {
        const val ASSET_DIR = "models"

        /** 지금 쓰는 모델. 바꾸려면 여기와 bundled-model/ 의 파일을 같이 바꾼다 */
        val DEFAULT = when(BuildConfig.MODEL_VARIANT) {
            "naver" -> HYPERCLOVA_1_5B
            "kanana" -> KANANA_2_1B
            else -> GEMMA3_1B
        }

        /**
         * Gemma 를 재배포할 때 넣어야 하는 고지 문구 (Gemma 이용약관 3.1).
         * APK 에 모델을 넣어 나눠 주는 순간 재배포에 해당한다.
         */
        val LICENSE_NOTICE: String get() = if (BuildConfig.MODEL_VARIANT == "kanana")
            "Kanana 1.5 2.1B · Kakao\nApache License 2.0\nDevQuasar Q4_K_M 양자화본 · 원문 LICENSE 및 변경 고지는 APK의 licenses/에 포함되어 있습니다."
        else if (BuildConfig.MODEL_VARIANT == "naver")
            "Powered by HyperCLOVA X\n내부 모델 비교용 · 공개 배포 금지\n" +
                "HyperCLOVA X SEED Model License Agreement 적용. NAVER 유사·경쟁 서비스 관련 별도 허가 여부 확인이 필요합니다."
        else "Gemma is provided under and subject to the Gemma Terms of Use found at ai.google.dev/gemma/terms"
    }
}
