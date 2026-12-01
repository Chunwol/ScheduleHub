package com.moa.schedulehub.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

data class ActivitySummary(
    val activity: ActivityFolder,
    val eventCount: Int,
    val sourceCount: Int,

    val nextEvent: ScheduleEvent?,
)

data class ActivityDetail(
    val activity: ActivityFolder,
    val events: List<ScheduleEvent>,
    val sources: List<ActivitySource>,
)

data class MonthStats(
    val month: YearMonth,

    val phases: Map<EventPhase, Int>,

    val categories: Map<Category, Int>,
) {
    val total: Int get() = phases.values.sum()

    fun ratio(category: Category): Double =
        if (total == 0) 0.0 else (categories[category] ?: 0).toDouble() / total
}

fun Workspace.activitySummaries(
    status: ActivityStatus? = null,
    category: Category? = null,
    query: String = "",
    now: LocalDateTime = LocalDateTime.now(),
): List<ActivitySummary> {
    val needle = query.trim()
    val eventsByActivity = events.groupBy { it.activityId }
    val sourceCounts = sources.groupingBy { it.activityId }.eachCount()
    return activities
        .filter { activity ->
            (status == null || activity.status == status) &&
                (category == null || activity.category == category) &&
                (needle.isEmpty() || activity.title.contains(needle, ignoreCase = true))
        }
        .map { activity ->
            val own = eventsByActivity[activity.id].orEmpty()
            ActivitySummary(
                activity = activity,
                eventCount = own.size,
                sourceCount = sourceCounts[activity.id] ?: 0,
                nextEvent = own.filter { !it.phase(now).isFinished }.minByOrNull { it.startAt ?: LocalDateTime.MAX },
            )
        }
}

fun Workspace.activityDetail(id: Long): ActivityDetail? {
    val activity = activities.firstOrNull { it.id == id } ?: return null
    return ActivityDetail(
        activity = activity,
        events = events.filter { it.activityId == id }.sortedBy { it.startAt },
        sources = sources.filter { it.activityId == id }.sortedByDescending { it.createdAt },
    )
}

fun Workspace.monthStats(month: YearMonth, now: LocalDateTime = LocalDateTime.now()): MonthStats {
    val inMonth = events.filter { it.startAt?.let(YearMonth::from) == month }
    val counted = inMonth.groupingBy { it.phase(now) }.eachCount()
    return MonthStats(
        month = month,
        phases = EventPhase.entries.associateWith { counted[it] ?: 0 },
        categories = inMonth.groupingBy { it.category }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<Category, Int>> { it.value }.thenBy { it.key.ordinal })
            .associate { it.key to it.value },
    )
}

data class DayGroup(val date: LocalDate, val events: List<ScheduleEvent>)

fun groupByStartDay(events: List<ScheduleEvent>, newestFirst: Boolean = false): List<DayGroup> {
    val groups = events
        .filter { it.startAt != null }
        .groupBy { it.startAt!!.toLocalDate() }
        .map { (date, list) -> DayGroup(date, list.sortedBy { it.startAt }) }
    return if (newestFirst) groups.sortedByDescending { it.date } else groups.sortedBy { it.date }
}

object MonthGrid {

    const val WEEKS = 6
    const val DAYS_PER_WEEK = 7

    data class Cell(
        val date: LocalDate,

        val inMonth: Boolean,
    )

    private val byStart = compareBy<ScheduleEvent> { it.startAt }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        .thenBy { it.id }

    fun of(month: YearMonth, firstDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY): List<Cell> {
        val start = month.atDay(1).with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
        return (0 until WEEKS * DAYS_PER_WEEK).map { offset ->
            val date = start.plusDays(offset.toLong())
            Cell(date, YearMonth.from(date) == month)
        }
    }

    fun groupByDate(
        events: List<ScheduleEvent>,
        maxSpanDays: Long = 14,
    ): Map<LocalDate, List<ScheduleEvent>> {
        val result = linkedMapOf<LocalDate, MutableList<ScheduleEvent>>()
        events.forEach { event ->
            val start = event.startAt?.toLocalDate() ?: return@forEach
            val end = event.endAt?.toLocalDate()?.takeIf { !it.isBefore(start) } ?: start
            val span = ChronoUnit.DAYS.between(start, end)
            val days = if (span > maxSpanDays) listOf(start, end) else (0..span).map { start.plusDays(it) }
            days.forEach { result.getOrPut(it) { mutableListOf() } += event }
        }
        return result.mapValues { (_, dayEvents) -> dayEvents.sortedWith(byStart) }
    }
}
