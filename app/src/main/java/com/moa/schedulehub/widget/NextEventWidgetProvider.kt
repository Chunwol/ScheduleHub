package com.moa.schedulehub.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.moa.schedulehub.R
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.feature.schedule.widget.WidgetContent
import java.time.LocalDate

/** 홈 화면 위젯 "다음 일정" (2x2). 가장 가까운 일정 1건을 크게 보여 준다 */
class NextEventWidgetProvider : EventWidgetProvider() {

    override fun views(context: Context, events: List<ScheduleEvent>, today: LocalDate): RemoteViews {
        val item = WidgetContent.build(events, today, 1).items.firstOrNull()
        val views = RemoteViews(context.packageName, R.layout.widget_next)
        val shown = if (item == null) View.GONE else View.VISIBLE
        views.setViewVisibility(R.id.dday, shown)
        views.setViewVisibility(R.id.title, shown)
        views.setViewVisibility(R.id.whenText, shown)
        views.setViewVisibility(R.id.empty, if (item == null) View.VISIBLE else View.GONE)
        if (item == null) {
            views.setOnClickPendingIntent(R.id.widgetRoot, openApp(context))
            return views
        }
        views.setTextViewText(R.id.dday, ddayText(item.dday))
        views.setTextColor(R.id.dday, ddayColor(item.dday))
        views.setTextViewText(R.id.title, item.title)
        views.setTextViewText(R.id.whenText, whenText(item))
        views.setOnClickPendingIntent(R.id.widgetRoot, openEvent(context, item.id))
        return views
    }
}
