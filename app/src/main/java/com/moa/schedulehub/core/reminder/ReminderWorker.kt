package com.moa.schedulehub.core.reminder

import com.moa.schedulehub.R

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
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.phase
import java.time.LocalDateTime

/** 예약한 시각이 되면 알림을 띄운다 */
internal class ReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, 0L)
        val start = inputData.getString(KEY_START)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val minutes = inputData.getInt(KEY_MINUTES, -1)
        if (minutes < 0) return Result.success()

        // 예약 취소 직전에 이미 시작한 작업도 현재 상태를 다시 확인한다.
        val current = com.moa.schedulehub.core.data.createEventRepository(applicationContext).find(id)
            ?: return Result.success()
        val scheduledTimeSpecified = inputData.getBoolean(
            KEY_TIME_SPECIFIED,
            start?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT } ?: false,
        )
        // 날짜를 옮겼거나 그 알림을 끈 뒤라면 띄우지 않는다
        if (!current.needsReminder || current.startAt != start || start == null ||
            current.timeSpecified != scheduledTimeSpecified || minutes !in current.reminders) return Result.success()
        // 폰이 꺼져 있는 등으로 늦어졌는데 일정까지 끝났으면 띄우지 않는다
        val now = LocalDateTime.now()
        if (current.phase(now) == EventPhase.ENDED) return Result.success()
        if (!canNotify(applicationContext)) return Result.success()
        ensureChannel(applicationContext)

        val ctx = applicationContext
        // "30분 뒤 시작 · 오후 2:00 · 공학관" 또는 "내일 · 하루 종일"
        // 많이 늦었으면 "30분 뒤 시작" 같은 말이 틀리므로 늦은 알림이라고 적는다
        val due = ReminderPlan.anchor(start, current.timeSpecified).minusMinutes(minutes.toLong())
        val body = listOfNotNull(
            if (now.isAfter(due.plusMinutes(LATE_MINUTES))) "늦게 도착한 알림"
            else ReminderPlan.lead(start, current.timeSpecified, minutes),
            EventFormats.timeOrNull(start, current.timeSpecified) ?: ctx.getString(R.string.reminder_all_day),
            current.place?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")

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

        val notification = NotificationCompat.Builder(ctx, ReminderContract.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle(current.title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        // 한 일정의 알림 여러 개가 서로 덮어쓰지 않게 일정마다 태그를 두고 분 값을 번호로 쓴다
        try {
            NotificationManagerCompat.from(ctx).notify("event-$id", minutes, notification)
        } catch (_: SecurityException) {
            // 확인 후 권한이 취소된 경우 알림을 건너뛴다.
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
