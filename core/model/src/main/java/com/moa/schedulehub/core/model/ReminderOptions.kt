package com.moa.schedulehub.core.model

/**
 * 일정 상세의 "알림 설정" 에서 고르는 값.
 *
 * 저장하는 건 시작 몇 분 전인지 하나다 (`event_reminders.minutesBefore`).
 * 선택지에 없는 값은 "직접 설정" 으로 들어온 것이다.
 */
object ReminderOptions {

    /** 일정 시간, 10분 전, 30분 전, 1시간 전, 1일 전 */
    val PRESETS: List<Int> = listOf(0, 10, 30, 60, 1440)

    fun isCustom(minutesBefore: Int): Boolean = minutesBefore !in PRESETS

    /** 0 → "일정 시간", 90 → "1시간 30분 전" */
    fun label(minutesBefore: Int): String =
        if (minutesBefore == 0) "일정 시간" else "${span(minutesBefore)} 전"

    /** 90 → "1시간 30분", 1440 → "1일" */
    fun span(minutes: Int): String {
        val days = minutes / 1440
        val hours = minutes % 1440 / 60
        val rest = minutes % 60
        return listOfNotNull(
            "${days}일".takeIf { days > 0 },
            "${hours}시간".takeIf { hours > 0 },
            "${rest}분".takeIf { rest > 0 },
        ).joinToString(" ")
    }

    /** 저장하기 좋게 다듬는다. 음수와 중복을 버리고 먼 것부터 놓는다 */
    fun normalize(minutesBefore: List<Int>): List<Int> =
        minutesBefore.filter { it >= 0 }.distinct().sortedDescending()
}
