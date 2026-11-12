package com.moa.schedulehub.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import com.moa.schedulehub.MainActivity
import com.moa.schedulehub.core.data.createEventRepository
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.feature.schedule.widget.MidnightRefresh
import com.moa.schedulehub.feature.schedule.widget.RenderGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap

abstract class EventWidgetProvider : AppWidgetProvider() {

    abstract fun views(context: Context, events: List<ScheduleEvent>, today: LocalDate): RemoteViews

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        draw(context.applicationContext, manager, this, appWidgetIds) { pending.finish() }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_MIDNIGHT) {
            val pending = goAsync()
            val app = context.applicationContext
            scope.launch {
                try {
                    refreshNow(app)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    override fun onEnabled(context: Context) = scheduleMidnight(context)

    override fun onDisabled(context: Context) {
        if (placedIds(context).isEmpty()) {
            context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
        }
    }

    companion object {
        private const val TAG = "EventWidget"
        private const val ACTION_MIDNIGHT = "com.moa.schedulehub.widget.MIDNIGHT"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val gates = ConcurrentHashMap<Class<*>, RenderGate>()

        private val providers: List<EventWidgetProvider> by lazy {
            listOf(UpcomingWidgetProvider(), NextEventWidgetProvider(), MonthWidgetProvider())
        }

        fun refresh(context: Context) {
            val app = context.applicationContext
            scope.launch { runCatching { refreshNow(app) } }
        }

        private fun refreshNow(app: Context) {
            val manager = AppWidgetManager.getInstance(app)
            providers.forEach { provider ->
                val ids = manager.getAppWidgetIds(ComponentName(app, provider.javaClass))
                if (ids.isNotEmpty()) draw(app, manager, provider, ids) {}
            }
            if (placedIds(app).isNotEmpty()) scheduleMidnight(app)
        }

        private fun draw(
            context: Context,
            manager: AppWidgetManager,
            provider: EventWidgetProvider,
            ids: IntArray,
            done: () -> Unit,
        ) {

            val gate = gates.getOrPut(provider.javaClass) { RenderGate() }
            val ticket = gate.begin()
            scope.launch {
                try {
                    val events = createEventRepository(context).all()
                    val today = LocalDate.now()
                    gate.applyIfLatest(ticket) {
                        ids.forEach { manager.updateAppWidget(it, provider.views(context, events, today)) }
                    }
                    scheduleMidnight(context)
                } catch (e: Exception) {
                    Log.w(TAG, "위젯을 그리지 못함: ${e.message}")
                } finally {
                    done()
                }
            }
        }

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun openEvent(context: Context, eventId: Long): PendingIntent {
            val detail = Intent(ReminderContract.ACTION_OPEN_EVENT)
                .setPackage(context.packageName)
                .putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
            return PendingIntent.getActivity(
                context, 1000 + eventId.toInt(), detail,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun placedIds(context: Context): IntArray {
            val manager = AppWidgetManager.getInstance(context)
            return providers.flatMap { manager.getAppWidgetIds(ComponentName(context, it.javaClass)).toList() }.toIntArray()
        }

        private fun scheduleMidnight(context: Context) {
            val at = MidnightRefresh.nextAt(ZonedDateTime.now()).toInstant().toEpochMilli()
            context.getSystemService(AlarmManager::class.java)
                .setWindow(AlarmManager.RTC, at, MidnightRefresh.WINDOW_MILLIS, midnightIntent(context))
        }

        private fun midnightIntent(context: Context): PendingIntent {
            val intent = Intent(context, UpcomingWidgetProvider::class.java).setAction(ACTION_MIDNIGHT)
            return PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
