package com.moa.schedulehub.feature.schedule.widget

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.Dday
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime

data class WidgetContent(
    val items: List<Item>,

    val overflowCount: Int,
) {

    data class Item(

        val id: Long,
        val title: String,
        val startAt: LocalDateTime,
        val dday: Dday,
        val category: Category,
        val subtitle: String? = null,
        val color: String? = null,
        val timeSpecified: Boolean = startAt.toLocalTime() != java.time.LocalTime.MIDNIGHT,
    )

    val isEmpty: Boolean get() = items.isEmpty() && overflowCount == 0

    companion object {

        const val DEFAULT_LIMIT = 3

        private val order = compareBy<Item> { it.startAt }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            .thenBy { it.id }

        fun build(
            events: List<ScheduleEvent>,
            today: LocalDate,
            limit: Int = DEFAULT_LIMIT,
        ): WidgetContent {
            val upcoming = events
                .filter { it.needsReminder }
                .mapNotNull { event ->

                    val start = event.startAt ?: return@mapNotNull null
                    Item(
                        id = event.id,
                        title = event.activityTitle ?: event.title,
                        startAt = start,
                        dday = Dday.between(today, start.toLocalDate()),
                        category = event.category,
                        subtitle = event.activityTitle?.let { event.title },
                        color = event.activityColor,
                        timeSpecified = event.timeSpecified,
                    )
                }
                .filter { it.dday.urgency != Dday.Urgency.PAST }
                .sortedWith(order)

            val shown = upcoming.take(limit.coerceAtLeast(0))
            return WidgetContent(items = shown, overflowCount = upcoming.size - shown.size)
        }
    }
}

object MidnightRefresh {
    const val WINDOW_MILLIS: Long = 10 * 60 * 1000L
    fun nextAt(now: ZonedDateTime): ZonedDateTime = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
}

class RenderGate {

    private var started = 0L
    private var applied = 0L

    @Synchronized
    fun begin(): Long = ++started

    @Synchronized
    fun applyIfLatest(ticket: Long, render: () -> Unit): Boolean {
        if (ticket < applied) return false
        render()
        applied = ticket
        return true
    }
}
