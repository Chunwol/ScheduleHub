package com.moa.schedulehub.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.moa.schedulehub.MainActivity
import com.moa.schedulehub.R
import com.moa.schedulehub.core.data.createEventRepository
import com.moa.schedulehub.core.model.Dday
import com.moa.schedulehub.core.model.EventFormats
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.feature.schedule.widget.MidnightRefresh
import com.moa.schedulehub.feature.schedule.widget.RenderGate
import com.moa.schedulehub.feature.schedule.widget.WidgetContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 홈 화면 위젯 "다가오는 일정".
 *
 * 무엇을 몇 개 보여 줄지는 [WidgetContent] 가 정하고, 여기서는 받은 내용을 칸에 채우기만 한다.
 * 일정이 바뀌면 앱이 [refresh] 를 부르고, 날짜가 바뀌는 자정 무렵에는 알람으로 한 번 더 그린다.
 */
class UpcomingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        render(context.applicationContext, manager, appWidgetIds) { pending.finish() }
    }

    override fun onEnabled(context: Context) = scheduleMidnight(context)

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
    }

    companion object {
        private const val TAG = "UpcomingWidget"
        private const val ROWS = WidgetContent.DEFAULT_LIMIT
        private val gate = RenderGate()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val rowIds = intArrayOf(R.id.row0, R.id.row1, R.id.row2)
        private val ddayIds = intArrayOf(R.id.dday0, R.id.dday1, R.id.dday2)
        private val titleIds = intArrayOf(R.id.title0, R.id.title1, R.id.title2)
        private val whenIds = intArrayOf(R.id.when0, R.id.when1, R.id.when2)

        /** 일정이 바뀌었을 때 앱이 부른다. 놓인 위젯이 없으면 아무것도 하지 않는다 */
        fun refresh(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, UpcomingWidgetProvider::class.java))
            if (ids.isNotEmpty()) render(app, manager, ids) {}
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray, done: () -> Unit) {
            // 읽기가 끝나는 순서는 보장되지 않아서, 나중에 시작한 요청의 내용이 옛 요청에 덮이지 않게 한다
            val ticket = gate.begin()
            scope.launch {
                try {
                    val content = WidgetContent.build(createEventRepository(context).all(), LocalDate.now(), ROWS)
                    gate.applyIfLatest(ticket) {
                        ids.forEach { manager.updateAppWidget(it, views(context, content)) }
                    }
                    scheduleMidnight(context)
                } catch (e: Exception) {
                    Log.w(TAG, "위젯을 그리지 못함: ${e.message}")
                } finally {
                    done()
                }
            }
        }

        private fun views(context: Context, content: WidgetContent): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_upcoming)
            val openApp = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widgetRoot, openApp)

            views.setViewVisibility(R.id.empty, if (content.isEmpty) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.overflow, if (content.overflowCount > 0) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.overflow, "외 ${content.overflowCount}건")

            for (i in 0 until ROWS) {
                val item = content.items.getOrNull(i)
                views.setViewVisibility(rowIds[i], if (item == null) View.GONE else View.VISIBLE)
                if (item == null) continue
                views.setTextViewText(ddayIds[i], ddayText(item.dday))
                val soon = item.dday.urgency == Dday.Urgency.TODAY || item.dday.urgency == Dday.Urgency.URGENT
                views.setTextColor(ddayIds[i], Color.parseColor(if (soon) "#E57373" else "#78B3DC"))
                views.setTextViewText(titleIds[i], item.title)
                val whenText = EventFormats.short(item.startAt, item.timeSpecified)
                views.setTextViewText(whenIds[i], item.subtitle?.let { "$it · $whenText" } ?: whenText)
                // 줄을 누르면 그 일정의 상세 화면. 화면 클래스는 모르므로 알림과 같은 약속한 액션으로 연다
                val detail = Intent(ReminderContract.ACTION_OPEN_EVENT)
                    .setPackage(context.packageName)
                    .putExtra(ReminderContract.EXTRA_EVENT_ID, item.id)
                views.setOnClickPendingIntent(
                    rowIds[i],
                    PendingIntent.getActivity(
                        context, 1000 + item.id.toInt(), detail,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
            return views
        }

        private fun ddayText(dday: Dday): String = if (dday.days == 0L) "오늘" else "D-${dday.days}"

        /** 날짜가 바뀌면 D-day 가 달라지므로 자정 무렵(10분 안)에 한 번 더 그린다. 정확한 알람 권한은 필요 없다 */
        private fun scheduleMidnight(context: Context) {
            val at = MidnightRefresh.nextAt(ZonedDateTime.now()).toInstant().toEpochMilli()
            context.getSystemService(AlarmManager::class.java)
                .setWindow(AlarmManager.RTC, at, MidnightRefresh.WINDOW_MILLIS, midnightIntent(context))
        }

        private fun midnightIntent(context: Context): PendingIntent {
            val ids = AppWidgetManager.getInstance(context)
                .getAppWidgetIds(ComponentName(context, UpcomingWidgetProvider::class.java))
            val intent = Intent(context, UpcomingWidgetProvider::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            return PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
