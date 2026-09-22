package com.moa.schedulehub.core.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.moa.schedulehub.core.model.EventFormats
import java.time.LocalDateTime

/** 예약한 시각이 되면 알림을 띄운다 */
internal class ReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, 0L)
        val title = inputData.getString(KEY_TITLE) ?: return Result.success()
        val place = inputData.getString(KEY_PLACE)
        val start = inputData.getString(KEY_START)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val kind = inputData.getString(KEY_KIND)
            ?.let { name -> ReminderPlan.Kind.entries.firstOrNull { it.name == name } }
            ?: return Result.success()

        // 예약 취소 직전에 이미 시작한 작업도 현재 상태를 다시 확인한다.
        val current = com.moa.schedulehub.core.data.createEventRepository(applicationContext).find(id)
            ?: return Result.success()
        val scheduledTimeSpecified = inputData.getBoolean(
            KEY_TIME_SPECIFIED,
            start?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT } ?: false,
        )
        if (!current.needsReminder || current.startAt != start ||
            current.timeSpecified != scheduledTimeSpecified) return Result.success()
        if (!canNotify(applicationContext)) return Result.success()
        ensureChannel(applicationContext)

        val ctx = applicationContext
        val whenText = when (kind) {
            ReminderPlan.Kind.DAY_BEFORE -> ctx.getString(
                R.string.reminder_day_before,
                EventFormats.timeOrNull(start, current.timeSpecified) ?: ctx.getString(R.string.reminder_all_day),
            )
            ReminderPlan.Kind.MORNING_OF -> ctx.getString(
                R.string.reminder_morning_of,
                ctx.getString(R.string.reminder_all_day),
            )
            ReminderPlan.Kind.HOUR_BEFORE -> ctx.getString(R.string.reminder_hour_before)
        }
        val body = listOfNotNull(whenText, place?.takeIf { it.isNotBlank() }).joinToString(" · ")

        // 눌렀을 때 상세 화면. 화면 클래스를 모르므로 약속한 액션으로 연다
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

        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(ctx).notify(notificationId(id, kind), notification)
        return Result.success()
    }

    companion object {
        const val KEY_ID = "id"
        const val KEY_TITLE = "title"
        const val KEY_PLACE = "place"
        const val KEY_START = "start"
        const val KEY_TIME_SPECIFIED = "time_specified"
        const val KEY_KIND = "kind"
        private const val CHANNEL_ID = "event_reminder"

        private fun notificationId(id: Long, kind: ReminderPlan.Kind) = (id * 10 + kind.ordinal).toInt()

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.reminder_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = context.getString(R.string.reminder_channel_desc) }
            )
        }
    }
}
