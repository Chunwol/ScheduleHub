package com.moa.schedulehub.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/*
 * 화면이 바로 그릴 수 있게 Workspace 를 묶어 주는 계산들.
 * DB 에 없는 값(개수, 다음 일정, 비율)은 전부 여기서 만든다.
 */

/** 활동 목록의 카드 한 장. "일정 2개 · 자료 2개" 와 다음 일정 */
data class ActivitySummary(
    val activity: ActivityFolder,
    val eventCount: Int,
    val sourceCount: Int,
    /** 아직 끝나지 않은 일정 중 가장 가까운 것. 없으면 null */
    val nextEvent: ScheduleEvent?,
)

/** 활동 상세의 세 탭(일정 / 상세 정보 / 자료)에 필요한 것 */
data class ActivityDetail(
    val activity: ActivityFolder,
    val events: List<ScheduleEvent>,
    val sources: List<ActivitySource>,
)

/** 마이 화면의 한 달 통계 */
data class MonthStats(
    val month: YearMonth,
    /** 네 상태 모두 들어 있다. 없는 상태는 0 */
    val phases: Map<EventPhase, Int>,
    /** 일정이 있는 분류만, 많은 순 */
    val categories: Map<Category, Int>,
) {
    val total: Int get() = phases.values.sum()

    /** 0.0 ~ 1.0. 그 달에 일정이 없으면 0 */
    fun ratio(category: Category): Double =
        if (total == 0) 0.0 else (categories[category] ?: 0).toDouble() / total
}

/**
 * 활동 카드 목록.
 *
 * @param status null 이면 진행 중과 완료를 모두 낸다
 * @param category null 이면 분류를 가리지 않는다
 */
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
                nextEvent = own.filter { it.phase(now) != EventPhase.DONE }.minByOrNull { it.startAt ?: LocalDateTime.MAX },
            )
        }
}

/** 없는 활동이면 null. 일정은 날짜순, 자료는 최근 것부터 */
fun Workspace.activityDetail(id: Long): ActivityDetail? {
    val activity = activities.firstOrNull { it.id == id } ?: return null
    return ActivityDetail(
        activity = activity,
        events = events.filter { it.activityId == id }.sortedBy { it.startAt },
        sources = sources.filter { it.activityId == id }.sortedByDescending { it.createdAt },
    )
}

/**
 * 그 달에 시작하는 일정으로 센다.
 *
 * 완료한 활동의 일정도 빼지 않는다. 활동을 완료하면 하위 일정이 모두 완료가 되므로
 * "완료" 칸에 들어간다.
 */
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

/** 일정 목록의 날짜 묶음. "9월 26일 토요일 · 2개" 한 줄과 그 아래 일정들 */
data class DayGroup(val date: LocalDate, val events: List<ScheduleEvent>)

/**
 * 시작일이 같은 일정끼리 묶는다.
 *
 * @param newestFirst 완료 탭처럼 지난 일정을 볼 때는 최근 것부터 보여 준다
 */
fun groupByStartDay(events: List<ScheduleEvent>, newestFirst: Boolean = false): List<DayGroup> {
    val groups = events
        .filter { it.startAt != null }
        .groupBy { it.startAt!!.toLocalDate() }
        .map { (date, list) -> DayGroup(date, list.sortedBy { it.startAt }) }
    return if (newestFirst) groups.sortedByDescending { it.date } else groups.sortedBy { it.date }
}
