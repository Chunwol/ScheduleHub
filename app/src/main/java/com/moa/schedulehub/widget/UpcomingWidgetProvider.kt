package com.moa.schedulehub.widget

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.moa.schedulehub.R
import com.moa.schedulehub.core.model.Dday
import com.moa.schedulehub.core.model.EventFormats
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.feature.schedule.widget.WidgetContent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 홈 화면 위젯 "다가오는 일정" (4x3, 3건).
 *
 * 무엇을 몇 개 보여 줄지는 [WidgetContent] 가 정하고, 여기서는 받은 내용을 칸에 채우기만 한다.
 * 줄마다 활동(없으면 분류) 색 막대와 D-day 배지가 붙는다.
 */
class UpcomingWidgetProvider : EventWidgetProvider() {

    override fun views(context: Context, events: List<ScheduleEvent>, today: LocalDate): RemoteViews {
        val content = WidgetContent.build(events, today, ROWS)
        val views = RemoteViews(context.packageName, R.layout.widget_upcoming)
        views.setOnClickPendingIntent(R.id.widgetRoot, openApp(context))
        views.setTextViewText(R.id.widgetDate, today.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREA)))

        views.setViewVisibility(R.id.empty, if (content.isEmpty) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.overflow, if (content.overflowCount > 0) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.overflow, "외 ${content.overflowCount}건")

        for (i in 0 until ROWS) {
            val item = content.items.getOrNull(i)
            views.setViewVisibility(rowIds[i], if (item == null) View.GONE else View.VISIBLE)
            if (item == null) continue
            views.setInt(barIds[i], "setBackgroundColor", Color.parseColor(item.color ?: item.category.color))
            views.setTextViewText(ddayIds[i], ddayBadge(item.dday))
            views.setTextColor(ddayIds[i], ddayColor(item.dday))
            views.setTextViewText(titleIds[i], item.title)
            views.setTextViewText(whenIds[i], whenText(item))
            views.setOnClickPendingIntent(rowIds[i], openEvent(context, item.id))
        }
        return views
    }

    private companion object {
        const val ROWS = WidgetContent.DEFAULT_LIMIT
        val rowIds = intArrayOf(R.id.row0, R.id.row1, R.id.row2)
        val barIds = intArrayOf(R.id.bar0, R.id.bar1, R.id.bar2)
        val ddayIds = intArrayOf(R.id.dday0, R.id.dday1, R.id.dday2)
        val titleIds = intArrayOf(R.id.title0, R.id.title1, R.id.title2)
        val whenIds = intArrayOf(R.id.when0, R.id.when1, R.id.when2)
    }
}

internal fun ddayText(dday: Dday): String = if (dday.days == 0L) "오늘" else "D-${dday.days}"

/** 배지용 표기: 당일은 D-DAY */
internal fun ddayBadge(dday: Dday): String = if (dday.days == 0L) "D-DAY" else "D-${dday.days}"

/** 오늘이나 3일 이내는 붉은색, 그 외는 파란색 */
internal fun ddayColor(dday: Dday): Int {
    val soon = dday.urgency == Dday.Urgency.TODAY || dday.urgency == Dday.Urgency.URGENT
    return Color.parseColor(if (soon) "#E57373" else "#78B3DC")
}

internal fun whenText(item: WidgetContent.Item): String {
    val whenText = EventFormats.short(item.startAt, item.timeSpecified)
    return item.subtitle?.let { "$it · $whenText" } ?: whenText
}
