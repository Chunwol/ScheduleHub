package com.moa.schedulehub.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

sealed interface EventValidation {

    data object Valid : EventValidation

    sealed class Invalid(val message: String) : EventValidation {
        data object BlankTitle : Invalid("제목을 입력하세요.")
        data object MissingStart : Invalid("시작일을 입력하세요.")
        data object EndNotAfterStart : Invalid("종료 일시는 시작 일시보다 늦어야 합니다.")
    }
}

object EventRules {

    const val TITLE_SIMILARITY_THRESHOLD = 0.7

    const val MIN_CONTAINED_LENGTH = 3

    fun validate(title: String, startAt: LocalDateTime?, endAt: LocalDateTime?): EventValidation =
        when {
            title.isBlank() -> EventValidation.Invalid.BlankTitle
            startAt == null -> EventValidation.Invalid.MissingStart
            endAt != null && !endAt.isAfter(startAt) -> EventValidation.Invalid.EndNotAfterStart
            else -> EventValidation.Valid
        }

    fun validate(event: ScheduleEvent): EventValidation {
        val start = event.startAt?.let { if (event.timeSpecified) it else it.toLocalDate().atStartOfDay() }
        val end = event.endAt?.let {

            if (event.endTimeSpecified) it else it.toLocalDate().atTime(java.time.LocalTime.MAX)
        }
        return validate(event.title, start, end)
    }

    fun isLikelyDuplicate(a: ScheduleEvent, b: ScheduleEvent): Boolean {
        if (a.startAt?.toLocalDate() != b.startAt?.toLocalDate()) return false
        return isSimilarTitle(a.title, b.title)
    }

    fun findDuplicate(candidate: ScheduleEvent, existing: Iterable<ScheduleEvent>): ScheduleEvent? =
        existing.firstOrNull { other ->
            val isSelf = candidate.id != 0L && other.id == candidate.id
            !isSelf && isLikelyDuplicate(candidate, other)
        }

    fun isSimilarTitle(a: String, b: String): Boolean {
        val x = normalizeTitle(a)
        val y = normalizeTitle(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true

        val (shorter, longer) = if (x.length <= y.length) x to y else y to x
        if (shorter.length >= MIN_CONTAINED_LENGTH && shorter in longer) return true

        return dice(x, y) >= TITLE_SIMILARITY_THRESHOLD
    }

    fun normalizeTitle(title: String): String = buildString {
        title.lowercase().forEach { if (it.isLetterOrDigit()) append(it) }
    }

    fun titleSimilarity(a: String, b: String): Double = dice(normalizeTitle(a), normalizeTitle(b))

    private fun dice(x: String, y: String): Double {
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.length < 2 || y.length < 2) return 0.0

        val remaining = HashMap<String, Int>()
        x.windowed(2).forEach { remaining[it] = (remaining[it] ?: 0) + 1 }
        var shared = 0
        y.windowed(2).forEach { gram ->
            val left = remaining[gram] ?: 0
            if (left > 0) {
                shared++
                remaining[gram] = left - 1
            }
        }
        return 2.0 * shared / ((x.length - 1) + (y.length - 1))
    }
}

enum class EventPhase(val label: String) {
    UPCOMING("예정"),
    ONGOING("진행 중"),

    ENDED("지난 일"),

    DONE("완료");

    val isFinished: Boolean get() = this == ENDED || this == DONE
}

fun ScheduleEvent.phase(now: LocalDateTime = LocalDateTime.now()): EventPhase {
    if (completedAt != null) return EventPhase.DONE

    val start = startAt ?: return EventPhase.UPCOMING

    val today = now.toLocalDate()
    val end = endAt
    val ended = if (end != null && endTimeSpecified) !now.isBefore(end)
    else today.isAfter((end ?: start).toLocalDate())
    if (ended) return EventPhase.ENDED

    val started = if (timeSpecified) {
        !now.isBefore(start)
    } else {

        val spansDays = end != null && end.toLocalDate().isAfter(start.toLocalDate())
        spansDays && !today.isBefore(start.toLocalDate())
    }
    return if (started) EventPhase.ONGOING else EventPhase.UPCOMING
}

enum class EventFilter(val label: String) {
    TODO("할 일"),
    PAST("지난 일"),
    DONE("완료");

    fun matches(phase: EventPhase): Boolean = when (this) {
        TODO -> phase == EventPhase.UPCOMING || phase == EventPhase.ONGOING
        PAST -> phase == EventPhase.ENDED
        DONE -> phase == EventPhase.DONE
    }

    fun swiped(toNext: Boolean): EventFilter =
        entries[(ordinal + if (toNext) 1 else -1).coerceIn(0, entries.size - 1)]

    companion object {
        fun of(phase: EventPhase): EventFilter = entries.first { it.matches(phase) }
    }
}

fun scheduleListOrder(events: List<ScheduleEvent>, now: LocalDateTime, filter: EventFilter?): List<ScheduleEvent> {
    fun rank(phase: EventPhase) = when (phase) {
        EventPhase.ONGOING -> 0
        EventPhase.UPCOMING -> 1
        EventPhase.ENDED -> 2
        EventPhase.DONE -> 3
    }
    val byDay = compareBy<ScheduleEvent> { it.startAt?.toLocalDate() ?: java.time.LocalDate.MAX }
    val days = if (filter == EventFilter.DONE) byDay.reversed() else byDay
    val order = (if (filter == null) compareBy<ScheduleEvent> { it.phase(now) == EventPhase.ENDED }.then(days) else days)
        .thenBy { rank(it.phase(now)) }
        .thenBy { it.startAt }
    return events.sortedWith(order)
}

data class Dday(val days: Long) {

    enum class Urgency {

        NORMAL,

        URGENT,

        TODAY,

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

fun ScheduleEvent.dday(today: LocalDate = LocalDate.now()): Dday? =
    startAt?.toLocalDate()?.let { Dday.between(today, it) }

object EventFormats {

    private val ko = Locale.KOREAN
    private val dayShort = DateTimeFormatter.ofPattern("M월 d일 (E)", ko)
    private val dayLong = DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E)", ko)
    private val time = DateTimeFormatter.ofPattern("a h:mm", ko)
    private val month = DateTimeFormatter.ofPattern("yyyy년 M월", ko)
    private val dayHeader = DateTimeFormatter.ofPattern("M월 d일 EEEE", ko)

    fun short(at: LocalDateTime, timeSpecified: Boolean = at.toLocalTime() != LocalTime.MIDNIGHT): String =
        if (!timeSpecified) at.format(dayShort)
        else "${at.format(dayShort)} ${at.format(time)}"

    fun long(event: ScheduleEvent): String? {
        val start = event.startAt ?: return null
        val head = if (!event.timeSpecified) start.format(dayLong)
        else "${start.format(dayLong)} ${start.format(time)}"
        val end = event.endAt ?: return head
        if (end == start || (!event.timeSpecified && end.toLocalDate() == start.toLocalDate())) return head
        return if (end.toLocalDate() == start.toLocalDate()) "$head ~ ${end.format(time)}"
        else "$head ~ ${short(end, event.timeSpecified)}"
    }

    fun month(date: LocalDate): String = date.format(month)

    fun dayHeader(date: LocalDate): String = date.format(dayHeader)

    fun timeOrNull(
        at: LocalDateTime?,
        timeSpecified: Boolean = at?.toLocalTime()?.let { it != LocalTime.MIDNIGHT } ?: false,
    ): String? = at?.takeIf { timeSpecified }?.format(time)
}

object ReminderOptions {

    val PRESETS: List<Int> = listOf(0, 10, 30, 60, 1440)

    fun isCustom(minutesBefore: Int): Boolean = minutesBefore !in PRESETS

    fun label(minutesBefore: Int): String =
        if (minutesBefore == 0) "일정 시간" else "${span(minutesBefore)} 전"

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

    fun normalize(minutesBefore: List<Int>): List<Int> =
        minutesBefore.filter { it >= 0 }.distinct().sortedDescending()
}
