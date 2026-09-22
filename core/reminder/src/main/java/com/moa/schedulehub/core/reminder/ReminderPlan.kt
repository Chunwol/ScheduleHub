package com.moa.schedulehub.core.reminder

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 일정 하나에 알림을 언제 띄울지 정한다.
 *
 * 교내 행사는 당일 아침에 알면 이미 늦는 경우가 많아 전날 알림을 기본으로 둔다.
 * 시간까지 아는 일정은 1시간 전에 한 번 더 알린다.
 *
 * 순수 계산이라 기기 없이 테스트한다.
 */
object ReminderPlan {

    enum class Kind {
        /** 전날 오전 9시 */
        DAY_BEFORE,

        /** 시간을 모르는 일정의 당일 오전 9시 */
        MORNING_OF,

        /** 시작 1시간 전 */
        HOUR_BEFORE,
    }

    data class Reminder(val kind: Kind, val at: LocalDateTime)

    /** 알림을 띄워도 괜찮은 아침 시각 */
    val MORNING: LocalTime = LocalTime.of(9, 0)

    /**
     * @param startAt 일정 시작
     * @param now     이미 지난 알림은 빼기 위한 기준
     * @param timeSpecified 원문 또는 사용자가 시각까지 지정했는지. 자정도 명시할 수 있다.
     */
    fun of(
        startAt: LocalDateTime?,
        now: LocalDateTime,
        timeSpecified: Boolean = startAt?.toLocalTime()?.let { it != LocalTime.MIDNIGHT } ?: false,
    ): List<Reminder> {
        if (startAt == null) return emptyList()
        val day = startAt.toLocalDate()
        if (if (timeSpecified) !startAt.isAfter(now) else day.isBefore(now.toLocalDate())) return emptyList()

        val candidates = buildList {
            add(Reminder(Kind.DAY_BEFORE, day.minusDays(1).atTime(MORNING)))
            if (timeSpecified) {
                add(Reminder(Kind.HOUR_BEFORE, startAt.minusHours(1)))
            } else {
                add(Reminder(Kind.MORNING_OF, day.atTime(MORNING)))
            }
        }
        return candidates
            .filter { it.at.isAfter(now) }
            // 같은 시각에 두 번 울리지 않게 한다
            .distinctBy { it.at }
            .sortedBy { it.at }
    }
}
