package com.moa.schedulehub.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.moa.schedulehub.ImportActivity
import com.moa.schedulehub.R

/** 홈 화면 위젯 "일정 추가" (4x1). 일정 데이터를 읽지 않아 갱신할 일이 없다 */
class QuickAddWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_add)
        views.setOnClickPendingIntent(
            R.id.widgetRoot,
            PendingIntent.getActivity(
                context, 2000, Intent(context, ImportActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        appWidgetIds.forEach { manager.updateAppWidget(it, views) }
    }
}
