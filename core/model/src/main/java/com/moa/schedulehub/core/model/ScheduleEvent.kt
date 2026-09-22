package com.moa.schedulehub.core.model

import java.time.LocalDateTime

/**
 * 저장된 일정 한 건.
 *
 * 원본(사진 URI 또는 붙여넣은 텍스트)과 인식 원문을 같이 들고 있는 게 핵심이다.
 * 나중에 항목 뽑는 방식을 고쳐도 [sourceText] 로 다시 처리할 수 있고,
 * 상세 화면에서 [imageUri] 로 포스터 원본을 다시 보여 줄 수 있다.
 */
data class ScheduleEvent(
    val id: Long = 0L,
    val title: String,
    /** 못 읽었으면 null. 사용자가 확인 화면에서 채운다. */
    val startAt: LocalDateTime? = null,
    val endAt: LocalDateTime? = null,
    val place: String? = null,
    val memo: String? = null,
    val category: Category = Category.ETC,
    /** 사용자가 직접 끝났다고 정리하는 상태. 날짜가 지났다는 뜻과는 구분한다. */
    val status: EventStatus = EventStatus.ACTIVE,
    /**
     * 신청 링크. 포스터의 QR 이나 글자에서 찾은 주소.
     * 포스터를 다시 꺼내 보지 않아도 일정에서 바로 신청하러 갈 수 있게 들고 있는다.
     */
    val link: String? = null,
    /** 촬영·선택한 원본 사진. 텍스트로 등록했으면 null */
    val imageUri: String? = null,
    /** OCR 로 읽은 원문 또는 사용자가 붙여넣은 텍스트 */
    val sourceText: String? = null,
    val createdAt: LocalDateTime = LocalDateTime.now(),
    val activityId: Long? = null,
    val sourceId: Long? = null,
    val timeSpecified: Boolean = startAt?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT } ?: false,
    /** 저장소에서 활동 정보와 합치는 표시용 값. 일정 자체 상태는 바꾸지 않는다. */
    val activityTitle: String? = null,
    val activityColor: String? = null,
    val activityStatus: ActivityStatus? = null,
) {
    val isVisible: Boolean get() = status != EventStatus.CANCELLED &&
        (activityStatus == null || activityStatus == ActivityStatus.ACTIVE)
    val needsReminder: Boolean get() = isVisible && status == EventStatus.ACTIVE
    val hasDate: Boolean get() = startAt != null
    val hasLink: Boolean get() = !link.isNullOrBlank()
}

enum class Category(val label: String) {
    CONTEST("공모전"),
    LECTURE("특강"),
    ACADEMIC("학사"),
    CLUB("동아리"),
    EMPLOYMENT("취업"),
    VOLUNTEER("봉사"),
    CULTURE("문화"),
    ETC("기타"),
    ;

    companion object {
        fun fromLabel(label: String?): Category =
            entries.firstOrNull { it.label == label?.trim() } ?: ETC
    }
}

enum class EventStatus(val label: String) {
    ACTIVE("진행 중"),
    COMPLETED("완료"),
    CANCELLED("취소"),
    ;

    companion object {
        fun fromName(value: String?): EventStatus =
            entries.firstOrNull { it.name == value } ?: ACTIVE
    }
}
