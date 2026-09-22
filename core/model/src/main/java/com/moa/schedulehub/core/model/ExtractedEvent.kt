package com.moa.schedulehub.core.model

import java.time.LocalDateTime

/**
 * 인식 문자열에서 뽑아낸 **초안**. 그대로 저장하지 않는다.
 * 확인·수정 화면을 거쳐 [ScheduleEvent] 가 된다.
 *
 * 못 읽은 항목은 null 로 두고 화면에서 비워둔 채 표시한다.
 * (자동 입력 값을 그대로 저장하게 두면 틀린 일정이 쌓인다)
 */
data class ExtractedEvent(
    val title: String? = null,
    val startAt: LocalDateTime? = null,
    val endAt: LocalDateTime? = null,
    val place: String? = null,
    val category: Category = Category.ETC,
    /** 신청 링크. 포스터의 QR 이나 글자에서 찾은 주소 */
    val link: String? = null,
    /** 포스터를 한두 줄로 줄인 것. 메모 칸의 초안이 된다 */
    val summary: String? = null,
    /** 0.0 ~ 1.0. 낮으면 화면에서 사용자에게 한 번 더 확인하도록 표시 */
    val confidence: Float = 0f,
    /** 어느 경로로 뽑았는지. 디버깅·발표용 */
    val source: Source = Source.NONE,
    /** 날짜가 있는 같은 항목에서 시각을 읽었는지. null은 이전 추출 경로라 판정 정보가 없음. */
    val timeSpecified: Boolean? = null,
    val role: ScheduleRole = ScheduleRole.UNKNOWN,
    /** 정리된 문구가 아닌, 날짜를 읽은 OCR/입력 근거. 원본과 대조할 때 쓴다. */
    val evidenceText: String? = null,
    /** 'A 또는 B'처럼 원문 자체가 미확정이면 자동 선택하지 않는다. */
    val needsReview: Boolean = false,
    /** 날짜 없이 시각만 적힌 프로그램이 본행사의 날짜를 사용했는지. 본행사와 중복 제거하지 않는다. */
    val dateInherited: Boolean = false,
) {
    enum class Source { NONE, REGEX, LLM }

    val isEmpty: Boolean
        get() = title.isNullOrBlank() && startAt == null && place.isNullOrBlank()
}

enum class ScheduleRole { APPLICATION, SUBMISSION, ANNOUNCEMENT, REVIEW, INTERVIEW, EDUCATION, EVENT, NOTICE, UNKNOWN }
