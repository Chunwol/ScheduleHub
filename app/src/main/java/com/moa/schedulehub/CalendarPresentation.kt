package com.moa.schedulehub

import java.time.LocalDate
import java.time.DayOfWeek
import java.time.YearMonth

internal fun calendarScheduleInitialDate(isCalendarTab: Boolean, selectedDate: LocalDate): String? =
    selectedDate.takeIf { isCalendarTab }?.format(DATE_FORMAT)

internal enum class CalendarPresentation {
    DEFAULT,
    MONTH,
    AGENDA;

}

internal enum class CalendarDateStyle { TODAY, SELECTED, NORMAL }

internal fun calendarDraggedHeight(currentHeight: Float, deltaY: Float, maximumHeight: Int): Float =
    (currentHeight + deltaY).coerceIn(0f, maximumHeight.toFloat())

internal fun calendarCollapseAlpha(height: Int, defaultHeight: Int): Float =
    (height.toFloat() / defaultHeight.coerceAtLeast(1)).coerceIn(0f, 1f)

internal fun calendarExpansionProgress(height: Int, defaultHeight: Int, monthHeight: Int): Float =
    ((height - defaultHeight).toFloat() / (monthHeight - defaultHeight).coerceAtLeast(1)).coerceIn(0f, 1f)

internal fun calendarDateStyle(isToday: Boolean, isSelected: Boolean): CalendarDateStyle = when {
    isToday -> CalendarDateStyle.TODAY
    isSelected -> CalendarDateStyle.SELECTED
    else -> CalendarDateStyle.NORMAL
}

internal fun calendarPresentationForHeight(height: Int, agendaHeight: Int, defaultHeight: Int, monthHeight: Int): CalendarPresentation {
    val boundedHeight = height.coerceIn(agendaHeight, monthHeight)
    return listOf(
        CalendarPresentation.AGENDA to agendaHeight,
        CalendarPresentation.DEFAULT to defaultHeight,
        CalendarPresentation.MONTH to monthHeight,
    ).minBy { kotlin.math.abs(boundedHeight - it.second) }.first
}

internal fun calendarMonthWeekCount(month: YearMonth, firstDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY): Int {
    val leadingDays = (month.atDay(1).dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    return (leadingDays + month.lengthOfMonth() + 6) / 7
}

internal data class CalendarCellTitles(
    val visibleTitles: List<String>,
    val overflowCount: Int,
)

internal fun calendarCellTitles(titles: List<String>, limit: Int = 2): CalendarCellTitles {
    val visible = titles.filter { it.isNotBlank() }.take(limit.coerceAtLeast(0))
    val total = titles.count { it.isNotBlank() }
    return CalendarCellTitles(visible, (total - visible.size).coerceAtLeast(0))
}

internal enum class ScheduleGesture { NONE, CALENDAR }

internal fun scheduleGestureFor(
    dx: Float,
    dy: Float,
    slop: Int,
    listAtTop: Boolean,
    calendarCollapsed: Boolean,
    onHandle: Boolean,
): ScheduleGesture {
    val absX = kotlin.math.abs(dx)
    val absY = kotlin.math.abs(dy)
    if (absY <= slop || absX >= absY) return ScheduleGesture.NONE
    return when {
        dy > 0 && (listAtTop || onHandle) -> ScheduleGesture.CALENDAR
        dy < 0 && onHandle && !calendarCollapsed -> ScheduleGesture.CALENDAR
        else -> ScheduleGesture.NONE
    }
}

private val DAY_PAGER_START: LocalDate = LocalDate.of(1900, 1, 1)
internal val DAY_PAGER_COUNT: Int =
    (java.time.temporal.ChronoUnit.DAYS.between(DAY_PAGER_START, LocalDate.of(2100, 12, 31)) + 1).toInt()

internal fun dayPagerPosition(date: LocalDate): Int =
    java.time.temporal.ChronoUnit.DAYS.between(DAY_PAGER_START, date).toInt().coerceIn(0, DAY_PAGER_COUNT - 1)

internal fun dayPagerDate(position: Int): LocalDate = DAY_PAGER_START.plusDays(position.toLong())

internal fun calendarRowHeight(viewportHeight: Int, headerHeight: Int, weekCount: Int, minimumRowHeight: Int): Int =
    ((viewportHeight - headerHeight) / weekCount.coerceAtLeast(1)).coerceAtLeast(minimumRowHeight)

internal fun glyphCenterShift(boxStart: Float, boxEnd: Float, glyphStart: Float, glyphEnd: Float): Float =
    (boxStart + boxEnd) / 2f - (glyphStart + glyphEnd) / 2f

private const val CELL_NUMBER_AREA_DP = 32f
private const val CELL_TITLE_ROW_DP = 21f
private const val CELL_OVERFLOW_ROW_DP = 16f
internal const val CELL_TITLE_MAX = 3

internal fun calendarTitleLimit(rowHeightDp: Float, titleCount: Int, max: Int = CELL_TITLE_MAX): Int {
    val available = rowHeightDp - CELL_NUMBER_AREA_DP
    val fitWithoutOverflow = (available / CELL_TITLE_ROW_DP).toInt()
    if (titleCount <= minOf(fitWithoutOverflow, max)) return titleCount.coerceAtLeast(0)
    return ((available - CELL_OVERFLOW_ROW_DP) / CELL_TITLE_ROW_DP).toInt().coerceIn(0, max)
}
