package com.moa.schedulehub.core.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.moa.schedulehub.R
import com.moa.schedulehub.core.model.EventFormats
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.ReminderOptions
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.phase
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

interface ReminderScheduler {
    fun sync(events: List<ScheduleEvent>)
}

fun createReminderScheduler(context: Context): ReminderScheduler =
    WorkManagerReminderScheduler(context.applicationContext)

internal class WorkManagerReminderScheduler(private val context: Context) : ReminderScheduler {

    private val workManager by lazy { WorkManager.getInstance(context) }

    private val scheduled = mutableMapOf<Long, String>()

    @Synchronized
    override fun sync(events: List<ScheduleEvent>) {
        val now = LocalDateTime.now()

        val current = events.filter { it.needsReminder }.associateBy { it.id }

        (scheduled.keys - current.keys).forEach { id ->
            workManager.cancelAllWorkByTag(tagFor(id))
            scheduled.remove(id)
        }

        current.values.forEach { event ->

            val signature = "${event.title}|${event.startAt}|${event.place}|${event.timeSpecified}|${event.reminders.sorted()}"
            if (scheduled[event.id] == signature) return@forEach

            ReminderPlan.of(event.startAt, now, event.timeSpecified, event.reminders).forEach { reminder ->
                val delay = Duration.between(now, reminder.at).toMillis().coerceAtLeast(0)
                val request = OneTimeWorkRequestBuilder<ReminderWorker>()
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .addTag(tagFor(event.id))
                    .setInputData(
                        workDataOf(
                            ReminderWorker.KEY_ID to event.id,
                            ReminderWorker.KEY_START to event.startAt?.toString(),
                            ReminderWorker.KEY_TIME_SPECIFIED to event.timeSpecified,
                            ReminderWorker.KEY_MINUTES to reminder.minutesBefore,
                        )
                    )
                    .build()
                workManager.enqueueUniqueWork(
                    "reminder-${event.id}-${reminder.minutesBefore}",
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            }
            scheduled[event.id] = signature
        }
        Log.d(TAG, "알림 예약 맞춤: 일정 ${current.size}건")
    }

    private fun tagFor(id: Long) = "reminder-event-$id"

    private companion object {
        const val TAG = "ReminderScheduler"
    }
}

object ReminderContract {
    const val ACTION_OPEN_EVENT = "com.moa.schedulehub.action.OPEN_EVENT"
    const val EXTRA_EVENT_ID = "event_id"

    const val CHANNEL_ID = "event_reminder"
}

object ReminderPlan {

    data class Reminder(val minutesBefore: Int, val at: LocalDateTime)

    val MORNING: LocalTime = LocalTime.of(9, 0)

    fun of(
        startAt: LocalDateTime?,
        now: LocalDateTime,
        timeSpecified: Boolean,
        minutesBefore: List<Int>,
    ): List<Reminder> {
        if (startAt == null) return emptyList()
        val anchor = anchor(startAt, timeSpecified)
        return minutesBefore
            .filter { it >= 0 }
            .distinct()
            .map { Reminder(it, anchor.minusMinutes(it.toLong())) }
            .filter { it.at.isAfter(now) }
            .sortedBy { it.at }
    }

    fun anchor(startAt: LocalDateTime, timeSpecified: Boolean): LocalDateTime =
        if (timeSpecified) startAt else startAt.toLocalDate().atTime(MORNING)

    fun lead(startAt: LocalDateTime, timeSpecified: Boolean, minutesBefore: Int): String {
        if (timeSpecified) {
            return if (minutesBefore == 0) "지금 시작" else "${ReminderOptions.span(minutesBefore)} 뒤 시작"
        }
        val firedOn = anchor(startAt, false).minusMinutes(minutesBefore.toLong()).toLocalDate()
        return when (val days = ChronoUnit.DAYS.between(firedOn, startAt.toLocalDate())) {
            0L -> "오늘"
            1L -> "내일"
            else -> "${days}일 뒤"
        }
    }
}

internal class ReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, 0L)
        val start = inputData.getString(KEY_START)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val minutes = inputData.getInt(KEY_MINUTES, -1)
        if (minutes < 0) return Result.success()

        val current = com.moa.schedulehub.core.data.createEventRepository(applicationContext).find(id)
            ?: return Result.success()
        val scheduledTimeSpecified = inputData.getBoolean(
            KEY_TIME_SPECIFIED,
            start?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT } ?: false,
        )

        if (!current.needsReminder || current.startAt != start || start == null ||
            current.timeSpecified != scheduledTimeSpecified || minutes !in current.reminders) return Result.success()

        val now = LocalDateTime.now()
        if (current.phase(now) == EventPhase.ENDED) return Result.success()
        if (!canNotify(applicationContext)) return Result.success()
        ensureChannel(applicationContext)

        val ctx = applicationContext

        val due = ReminderPlan.anchor(start, current.timeSpecified).minusMinutes(minutes.toLong())
        val body = listOfNotNull(
            if (now.isAfter(due.plusMinutes(LATE_MINUTES))) "늦게 도착한 알림"
            else ReminderPlan.lead(start, current.timeSpecified, minutes),
            EventFormats.timeOrNull(start, current.timeSpecified) ?: ctx.getString(R.string.reminder_all_day),
            current.place?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")

        val open = Intent(ReminderContract.ACTION_OPEN_EVENT)
            .setPackage(ctx.packageName)
            .putExtra(ReminderContract.EXTRA_EVENT_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            ctx,
            id.toInt(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(ctx, ReminderContract.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle(current.title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(ctx).notify("event-$id", minutes, notification)
        } catch (_: SecurityException) {

            return Result.success()
        }
        return Result.success()
    }

    companion object {
        const val KEY_ID = "id"
        const val KEY_START = "start"
        const val KEY_TIME_SPECIFIED = "time_specified"
        const val KEY_MINUTES = "minutes_before"
        private const val LATE_MINUTES = 10L

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(ReminderContract.CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    ReminderContract.CHANNEL_ID,
                    context.getString(R.string.reminder_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = context.getString(R.string.reminder_channel_desc) }
            )
        }
    }
}
