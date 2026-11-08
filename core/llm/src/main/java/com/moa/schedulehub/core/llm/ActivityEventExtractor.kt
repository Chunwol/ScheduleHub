package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** 화면은 모델 실행 방식 대신 일정 추출과 처리 상태만 전달받는다. */
interface ActivityEventExtractor : EventExtractor {
    suspend fun warmUp() {}

    suspend fun extractActivity(
        source: RecognizedText,
        today: LocalDate = LocalDate.now(),
        diagnostics: ((ModelResponseTrace) -> Unit)? = null,
        onProgress: (String) -> Unit = {},
        /** 포스터 사진(JPEG/PNG 바이트). 클라우드 모델만 사용하고 나머지는 무시한다. */
        image: ByteArray? = null,
    ): Result<ActivityExtraction>
}
