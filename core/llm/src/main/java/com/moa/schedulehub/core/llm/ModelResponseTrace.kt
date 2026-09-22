package com.moa.schedulehub.core.llm

/** 공개 시험 자료를 진단할 때만 요청별로 받는다. 앱은 기본적으로 저장하거나 로그에 남기지 않는다. */
data class ModelResponseTrace(val model: String, val prompt: String, val response: String)

internal fun recordModelTrace(observer: ((ModelResponseTrace) -> Unit)?, trace: ModelResponseTrace) {
    // 진단 수신기의 파일 오류가 정상적인 일정 추출 결과를 바꾸지 않게 한다.
    if (observer != null) runCatching { observer(trace) }
}
