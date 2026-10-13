package com.moa.schedulehub.core.model

import java.time.LocalDateTime
import java.time.LocalTime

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
    /** 못 읽었으면 null. 초안일 때만 비어 있을 수 있고, **저장하려면 사용자가 채워야 한다** (Figma 의 시작일 *). */
    val startAt: LocalDateTime? = null,
    val endAt: LocalDateTime? = null,
    val place: String? = null,
    val memo: String? = null,
    val category: Category = Category.ETC,
    /**
     * 사용자가 "일정 완료"를 누른 시각. null 이면 아직 끝내지 않은 일정이다.
     * 날짜가 지났다는 뜻과는 다르다. 예정·진행 중·마감 임박은 저장하지 않고 시각으로 계산한다.
     */
    val completedAt: LocalDateTime? = null,
    /**
     * 신청 링크. 포스터의 QR 이나 글자에서 찾은 주소.
     * 포스터를 다시 꺼내 보지 않아도 일정에서 바로 신청하러 갈 수 있게 들고 있는다.
     */
    val link: String? = null,
    /**
     * 원본 사진. 저장소가 [sourceId] 의 자료에서 채워 주는 **표시용 값**이다.
     * 일정마다 복사해 두지 않는다 (포스터 한 장에서 일정이 여러 개 나와도 원본은 한 곳에만 있다).
     */
    val imageUri: String? = null,
    /** OCR 원문 또는 붙여넣은 텍스트. [imageUri] 와 같이 자료에서 채워지는 표시용 값 */
    val sourceText: String? = null,
    val createdAt: LocalDateTime = LocalDateTime.now(),
    val activityId: Long? = null,
    val sourceId: Long? = null,
    /** 시작 시각까지 아는지. false 면 날짜만 안다 */
    val timeSpecified: Boolean = startAt?.toLocalTime()?.let { it != LocalTime.MIDNIGHT } ?: false,
    /** 종료 시각까지 아는지. Figma 의 "선택 안함" 이면 false. 날짜만 있는 종료는 00:00 이나 23:59 로 들어온다 */
    val endTimeSpecified: Boolean = endAt?.toLocalTime()?.let { it != LocalTime.MIDNIGHT && it != END_OF_DAY } ?: false,
    /**
     * 알림 시각. 일정 시작보다 몇 분 전인지로 적는다 (0 = 일정 시간, 60 = 1시간 전, 1440 = 1일 전).
     * 비어 있으면 알림을 끈 것이다. 새로 만든 일정은 [DEFAULT_REMINDERS] 로 시작한다.
     */
    val reminders: List<Int> = DEFAULT_REMINDERS,
    /** 저장소에서 활동 정보와 합치는 표시용 값. 일정 자체 상태는 바꾸지 않는다. */
    val activityTitle: String? = null,
    val activityColor: String? = null,
    val activityStatus: ActivityStatus? = null,
) {
    val status: EventStatus get() = if (completedAt != null) EventStatus.COMPLETED else EventStatus.ACTIVE
    val isVisible: Boolean get() = activityStatus == null || activityStatus == ActivityStatus.ACTIVE
    val needsReminder: Boolean get() = isVisible && status == EventStatus.ACTIVE
    val hasDate: Boolean get() = startAt != null
    val hasLink: Boolean get() = !link.isNullOrBlank()

    companion object {
        /** 1일 전 + 1시간 전. 새 일정의 시작값이고, 바꾸거나 끄는 것은 일정마다 사용자가 한다 */
        val DEFAULT_REMINDERS: List<Int> = listOf(1440, 60)
        private val END_OF_DAY: LocalTime = LocalTime.of(23, 59)
    }
}

/** 완료 여부를 바꾼 복사본. 이미 완료한 일정을 다시 완료로 바꿔도 처음 완료한 시각을 지킨다 */
fun ScheduleEvent.withStatus(status: EventStatus, now: LocalDateTime = LocalDateTime.now()): ScheduleEvent =
    copy(completedAt = if (status == EventStatus.COMPLETED) completedAt ?: now else null)

/**
 * 일정과 활동이 함께 쓰는 분류. Figma 의 카테고리 선택(공모전·대회·취업·학교생활·동아리·기타)과 같다.
 *
 * DB 에는 라벨이 아니라 [name] 을 넣는다. 라벨은 화면 문구라 바뀔 수 있고,
 * 실제로 Figma 안에서도 `학교 활동` `학교생활` `학교 생활` 로 철자가 갈렸다.
 *
 * @param color 위젯 같은 곳에서 쓰는 기본 색. 화면 디자인이 정해지면 UI 쪽에서 덮어쓴다
 */
enum class Category(val label: String, val color: String) {
    CONTEST("공모전", "#5577C5"),
    COMPETITION("대회", "#B78024"),
    EMPLOYMENT("취업", "#087F8C"),
    SCHOOL("학교생활", "#8A72B4"),
    CLUB("동아리", "#C0587A"),
    ETC("기타", "#617385"),
    ;

    /** 공모전·대회처럼 접수 기간과 발표가 따로 있는 분류. 추출 규칙이 같이 다룬다 */
    val isContestLike: Boolean get() = this == CONTEST || this == COMPETITION

    companion object {
        /**
         * 이름(`SCHOOL`)이나 라벨(`학교생활`)로 찾는다. 공백은 무시한다.
         *
         * AI 모델은 프롬프트에 적힌 옛 분류(특강·학사·봉사·문화)로 답할 수 있어서 같이 받는다.
         * 새 분류에 딱 맞는 게 없는 봉사·문화는 기타로 보낸다.
         *
         * @return 알 수 없는 값이면 null. 모르는 값을 기타로 뭉개지 않고 호출한 쪽이 정하게 한다
         */
        fun parse(value: String?): Category? {
            val key = value?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) || it.label == key }
                ?: ALIASES[key]
        }

        fun fromLabel(label: String?): Category = parse(label) ?: ETC

        private val ALIASES = mapOf(
            "학교활동" to SCHOOL, "특강" to SCHOOL, "학사" to SCHOOL,
            "봉사" to ETC, "문화" to ETC,
        )
    }
}

/** 일정의 상태 중 **저장하는 것**은 완료 여부뿐이다. 나머지는 [ScheduleEvent.completedAt] 에서 읽는다 */
enum class EventStatus(val label: String) {
    ACTIVE("미완료"),
    COMPLETED("완료"),
}
