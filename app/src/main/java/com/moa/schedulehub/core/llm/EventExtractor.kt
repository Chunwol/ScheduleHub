package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/**
 * 인식한 문자열에서 일정 항목을 뽑아내는 방법.
 *
 * 구현을 갈아 끼울 수 있게 인터페이스로 둔다.
 * - [OnDeviceEventExtractor] : 기기 안에서 도는 Gemma
 * - [RegexEventExtractor]    : 모델이 없거나 실패했을 때 쓰는 폴백
 *
 * 둘 다 통신하지 않는다. 외부 AI API 는 쓰지 않는 게 이 앱의 전제다.
 */
interface EventExtractor {

    /** 화면에 표시할 이름 (설정·디버깅용) */
    val name: String

    /**
     * @param text  OCR 로 읽었거나 사용자가 붙여넣은 원문
     * @param today 연도가 없는 날짜를 해석할 기준일
     */
    suspend fun extract(text: String, today: LocalDate = LocalDate.now()): Result<ExtractedEvent>

    /**
     * 사진에서 읽은 결과로 뽑는다.
     *
     * 글자 크기까지 쓸 수 있는 구현은 이걸 재정의한다(포스터는 제목이 제일 크다).
     * 모델처럼 글자만 보면 되는 구현은 그대로 두면 된다.
     */
    suspend fun extract(
        recognized: RecognizedText,
        today: LocalDate = LocalDate.now(),
    ): Result<ExtractedEvent> = extract(recognized.text, today)
}
