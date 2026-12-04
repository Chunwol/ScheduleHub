package com.moa.schedulehub.feature.schedule.home

import com.moa.schedulehub.core.model.MonthGrid
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.EventFilter
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.groupByStartDay
import com.moa.schedulehub.core.model.phase
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** 홈 화면이 그리는 모든 것. 계산은 여기서 끝내고 화면은 그리기만 한다 */
data class HomeState(
    val events: List<ScheduleEvent> = emptyList(),
    val mode: Mode = Mode.CALENDAR,
    val month: YearMonth = YearMonth.now(),
    val selected: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val query: String = "",
    val category: Category? = null,
    val status: EventStatus? = EventStatus.ACTIVE,
    val filter: EventFilter? = null,
    val now: LocalDateTime = today.atStartOfDay(),
) {
    enum class Mode { CALENDAR, LIST }

    private val matchingEvents: List<ScheduleEvent> by lazy {
        val needle = query.trim()
        events.filter { event ->
            (category == null || event.category == category) &&
                (needle.isBlank() || listOf(event.title, event.activityTitle, event.place, event.memo, event.sourceText)
                    .any { it?.contains(needle, ignoreCase = true) == true })
        }
    }

    private fun shows(phase: EventPhase): Boolean = filter?.matches(phase) ?: when (status) {
        EventStatus.ACTIVE -> phase != EventPhase.DONE
        EventStatus.COMPLETED -> phase == EventPhase.DONE
        null -> true
    }
    private val newestFirst get() = filter == EventFilter.DONE || (filter == null && status == EventStatus.COMPLETED)
    val filteredEvents: List<ScheduleEvent> by lazy {
        matchingEvents.filter { shows(it.phase(now)) }
    }
    val dayGroups by lazy { groupByStartDay(filteredEvents, newestFirst = newestFirst) }

    // 목록의 완료 탭을 눌러도 달력의 다른 일정은 그대로 남긴다.
    val byDate: Map<LocalDate, List<ScheduleEvent>> by lazy { MonthGrid.groupByDate(matchingEvents.filter { it.isVisible }) }

    val cells: List<MonthGrid.Cell> by lazy { MonthGrid.of(month) }

    /** 달력에서 고른 날의 일정. 시간 순 */
    val selectedEvents: List<ScheduleEvent> by lazy {
        byDate[selected].orEmpty().sortedBy { it.startAt }
    }

    val listItems: List<ScheduleListItem> by lazy { ScheduleSections.build(filteredEvents, today) }

    /** 툴바 아래 한 줄 요약에 쓴다 */
    val upcomingCount: Int by lazy {
        filteredEvents.count { e -> e.startAt?.toLocalDate()?.let { !it.isBefore(today) } == true }
    }
}

/** 목록 탭의 한 줄. 구역 제목이거나 일정 카드 */
sealed interface ScheduleListItem {
    data class Section(val kind: Kind, val count: Int) : ScheduleListItem {
        enum class Kind { UPCOMING, UNDATED, PAST }
    }

    data class Event(val event: ScheduleEvent) : ScheduleListItem
}

/**
 * 목록을 "다가오는 일정 / 날짜 미정 / 지난 일정" 으로 나눈다.
 *
 * 지난 일정을 섞어 두면 정작 챙겨야 할 일정이 아래로 밀린다.
 * 다가오는 일정은 가까운 순, 지난 일정은 최근 것부터 보여 준다.
 */
object ScheduleSections {

    fun build(events: List<ScheduleEvent>, today: LocalDate): List<ScheduleListItem> {
        val upcoming = events
            .filter { e -> e.startAt?.toLocalDate()?.let { !it.isBefore(today) } == true }
            .sortedBy { it.startAt }
        val undated = events.filter { it.startAt == null }.sortedByDescending { it.createdAt }
        val past = events
            .filter { e -> e.startAt?.toLocalDate()?.isBefore(today) == true }
            .sortedByDescending { it.startAt }

        return buildList {
            section(ScheduleListItem.Section.Kind.UPCOMING, upcoming)
            section(ScheduleListItem.Section.Kind.UNDATED, undated)
            section(ScheduleListItem.Section.Kind.PAST, past)
        }
    }

    private fun MutableList<ScheduleListItem>.section(
        kind: ScheduleListItem.Section.Kind,
        events: List<ScheduleEvent>,
    ) {
        if (events.isEmpty()) return
        add(ScheduleListItem.Section(kind, events.size))
        events.forEach { add(ScheduleListItem.Event(it)) }
    }
}
