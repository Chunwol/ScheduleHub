package com.moa.schedulehub.feature.schedule.detail

import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.EventFormats
import java.time.LocalDateTime

/**
 * 내보낼 글. 안드로이드 없이 만들 수 있게 순수 함수로 두고 테스트한다.
 */
object ShareText {

    /** 카톡 등으로 보낼 메시지 */
    fun message(event: ScheduleEvent): String = buildString {
        appendLine("[${event.category.label}] ${event.title}")
        EventFormats.long(event)?.let { appendLine("일시: $it") }
        event.place?.takeIf { it.isNotBlank() }?.let { appendLine("장소: $it") }
        event.link?.takeIf { it.isNotBlank() }?.let { appendLine("신청: $it") }
        event.memo?.takeIf { it.isNotBlank() }?.let { appendLine().appendLine(it) }
    }.trimEnd()

    /** 캘린더 앱의 설명 칸 */
    fun description(event: ScheduleEvent): String = buildString {
        event.memo?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
        event.link?.takeIf { it.isNotBlank() }?.let { appendLine("신청: $it") }
    }.trimEnd()
}

/**
 * 캘린더에 넣을 시작·끝.
 *
 * 종일 여부는 시각 값이 아니라 저장된 표식으로 판단한다.
 * 종일 일정의 끝은 외부 캘린더 규약대로 마지막 날의 다음 날 0시다.
 */
data class EventTimeWindow(val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean) {

    companion object {
        /** 끝 시간을 모를 때 잡는 길이 */
        const val DEFAULT_HOURS = 1L

        fun of(event: ScheduleEvent): EventTimeWindow? {
            val start = event.startAt ?: return null
            val allDay = !event.timeSpecified
            val end = event.endAt?.takeIf { it.isAfter(start) }
            return if (allDay) {
                val lastDay = (end ?: start).toLocalDate()
                EventTimeWindow(start.toLocalDate().atStartOfDay(), lastDay.plusDays(1).atStartOfDay(), true)
            } else {
                EventTimeWindow(start, end ?: start.plusHours(DEFAULT_HOURS), false)
            }
        }
    }
}
