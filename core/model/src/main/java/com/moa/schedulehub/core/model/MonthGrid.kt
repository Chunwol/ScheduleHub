package com.moa.schedulehub.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * 월간 달력 한 장에 들어갈 칸들.
 *
 * 항상 6주(42칸)를 만든다. 달마다 5주·6주가 섞이면 달을 넘길 때마다
 * 달력 높이가 바뀌어 아래 일정 목록이 위아래로 튄다.
 */
object MonthGrid {

    const val WEEKS = 6
    const val DAYS_PER_WEEK = 7

    data class Cell(
        val date: LocalDate,
        /** 이번 달에 속한 날인지. 앞뒤 달의 날은 흐리게 보여 준다 */
        val inMonth: Boolean,
    )

    /**
     * 같은 날 안의 순서. 시작 시각이 같으면 제목, 제목까지 같으면 먼저 저장한 일정(id).
     * 끝까지 정해 두지 않으면 저장소가 주는 순서에 따라 갱신할 때마다 줄이 뒤바뀐다.
     * 전날 시작해 이어지는 일정은 시작 시각이 더 이르므로 그날 맨 위에 온다.
     */
    private val byStart = compareBy<ScheduleEvent> { it.startAt }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        .thenBy { it.id }

    /**
     * @param firstDayOfWeek 한국 달력은 일요일 시작이 익숙하다
     */
    fun of(month: YearMonth, firstDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY): List<Cell> {
        val start = month.atDay(1).with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
        return (0 until WEEKS * DAYS_PER_WEEK).map { offset ->
            val date = start.plusDays(offset.toLong())
            Cell(date, YearMonth.from(date) == month)
        }
    }

    /**
     * 일정을 날짜별로 묶는다. 여러 날에 걸친 일정은 걸친 날마다 넣는다.
     * 한 날 안에서는 시작 시각 순이다. 달력 칸의 점 순서와 그날 목록 순서가 달라지면 헷갈린다.
     *
     * 모집 기간처럼 한 달 넘게 걸친 일정이 달력 전체를 점으로 덮지 않게
     * 시작일과 종료일이 [maxSpanDays] 일보다 더 벌어지면 시작일에만 표시한다.
     * 종료가 시작보다 앞서면 잘못 읽은 값으로 보고 시작일에만 둔다.
     */
    fun groupByDate(
        events: List<ScheduleEvent>,
        maxSpanDays: Long = 14,
    ): Map<LocalDate, List<ScheduleEvent>> {
        val result = linkedMapOf<LocalDate, MutableList<ScheduleEvent>>()
        events.forEach { event ->
            val start = event.startAt?.toLocalDate() ?: return@forEach
            val end = event.endAt?.toLocalDate()?.takeIf { !it.isBefore(start) } ?: start
            val span = ChronoUnit.DAYS.between(start, end)
            val last = if (span > maxSpanDays) start else end
            var day = start
            while (!day.isAfter(last)) {
                result.getOrPut(day) { mutableListOf() } += event
                day = day.plusDays(1)
            }
        }
        return result.mapValues { (_, dayEvents) -> dayEvents.sortedWith(byStart) }
    }
}
