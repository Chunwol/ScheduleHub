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
    ): Result<ActivityExtraction>
}
