package com.moa.schedulehub.core.model

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 오늘부터 일정까지 남은 날수.
 *
 * 목록·상세·위젯·알림이 모두 같은 규칙으로 "급한 일정" 을 판단해야 해서 한곳에 모았다.
 * 화면마다 따로 계산하면 목록은 빨간색인데 위젯은 아닌 식으로 어긋난다.
 */
data class Dday(val days: Long) {

    enum class Urgency {
        /** 여유 있음 */
        NORMAL,

        /** [URGENT_DAYS] 안으로 들어옴. 놓치기 쉬운 구간이라 색을 바꿔 보여 준다 */
        URGENT,

        /** 오늘 */
        TODAY,

        /** 이미 지남 */
        PAST,
    }

    val urgency: Urgency
        get() = when {
            days < 0 -> Urgency.PAST
            days == 0L -> Urgency.TODAY
            days <= URGENT_DAYS -> Urgency.URGENT
            else -> Urgency.NORMAL
        }

    companion object {
        const val URGENT_DAYS = 3L

        fun between(today: LocalDate, target: LocalDate): Dday =
            Dday(ChronoUnit.DAYS.between(today, target))
    }
}

/** 날짜가 없는 일정이면 null */
fun ScheduleEvent.dday(today: LocalDate = LocalDate.now()): Dday? =
    startAt?.toLocalDate()?.let { Dday.between(today, it) }
