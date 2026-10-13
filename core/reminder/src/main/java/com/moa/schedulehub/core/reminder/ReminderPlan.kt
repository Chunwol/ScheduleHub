package com.moa.schedulehub.core.reminder

import com.moa.schedulehub.core.model.ReminderOptions
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * 일정 하나에 알림을 언제 띄울지 정한다.
 *
 * 언제 알릴지는 일정마다 사용자가 고른다 (`event_reminders`, 시작 몇 분 전인지).
 * 여기서는 그 값을 실제 시각으로 바꾸기만 한다. 순수 계산이라 기기 없이 테스트한다.
 */
object ReminderPlan {

    /** @property minutesBefore 사용자가 고른 값. 0 은 일정 시간 */
    data class Reminder(val minutesBefore: Int, val at: LocalDateTime)

    /** 시각을 모르는 일정은 이 시각에 시작하는 것처럼 계산한다. 자정 기준이면 "1일 전" 이 한밤중에 울린다 */
    val MORNING: LocalTime = LocalTime.of(9, 0)

    /**
     * @param startAt       일정 시작
     * @param now           이미 지난 알림은 빼기 위한 기준
     * @param timeSpecified 시작 시각을 아는지. 모르면 그날 [MORNING] 을 기준으로 삼는다
     * @param minutesBefore 일정에 저장된 알림 목록. 비어 있으면 알림을 끈 일정이다
     */
    fun of(
        startAt: LocalDateTime?,
        now: LocalDateTime,
        timeSpecified: Boolean,
        minutesBefore: List<Int>,
    ): List<Reminder> {
        if (startAt == null) return emptyList()
        val anchor = anchor(startAt, timeSpecified)
        return minutesBefore
            .filter { it >= 0 }
            .distinct()
            .map { Reminder(it, anchor.minusMinutes(it.toLong())) }
            .filter { it.at.isAfter(now) }
            .sortedBy { it.at }
    }

    fun anchor(startAt: LocalDateTime, timeSpecified: Boolean): LocalDateTime =
        if (timeSpecified) startAt else startAt.toLocalDate().atTime(MORNING)

    /**
     * 알림에 적을 "언제" 한 마디.
     *
     * 시각을 아는 일정은 "30분 뒤 시작" 처럼 남은 시간을, 날짜만 아는 일정은 "내일" 처럼 날짜를 말한다.
     * 날짜만 아는 일정에 "1시간 뒤 시작" 이라고 하면 없는 시각을 지어내는 셈이라서다.
     */
    fun lead(startAt: LocalDateTime, timeSpecified: Boolean, minutesBefore: Int): String {
        if (timeSpecified) {
            return if (minutesBefore == 0) "지금 시작" else "${ReminderOptions.span(minutesBefore)} 뒤 시작"
        }
        val firedOn = anchor(startAt, false).minusMinutes(minutesBefore.toLong()).toLocalDate()
        return when (val days = ChronoUnit.DAYS.between(firedOn, startAt.toLocalDate())) {
            0L -> "오늘"
            1L -> "내일"
            else -> "${days}일 뒤"
        }
    }
}
