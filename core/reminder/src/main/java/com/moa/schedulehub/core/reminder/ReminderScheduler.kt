package com.moa.schedulehub.core.reminder

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * 저장된 일정 목록에 맞춰 알림 예약을 맞춘다.
 *
 * 저장·수정·삭제하는 곳마다 알림을 따로 걸고 지우면 한 군데만 빠져도 유령 알림이 남는다.
 * 그래서 **일정 목록 전체를 받아 예약을 그에 맞추는 방법 하나만** 둔다.
 * 앱은 저장소를 지켜보다가 목록이 바뀔 때마다 [sync] 를 부르면 된다.
 *
 * WorkManager 에 맡기므로 앱을 꺼도, 폰을 재부팅해도 예약이 남는다.
 */
interface ReminderScheduler {
    fun sync(events: List<ScheduleEvent>)
}

fun createReminderScheduler(context: Context): ReminderScheduler =
    WorkManagerReminderScheduler(context.applicationContext)

internal class WorkManagerReminderScheduler(private val context: Context) : ReminderScheduler {

    private val workManager by lazy { WorkManager.getInstance(context) }

    /** 마지막으로 예약한 내용. 바뀐 일정만 다시 건다 */
    private val scheduled = mutableMapOf<Long, String>()
    private var firstSync = true

    @Synchronized
    override fun sync(events: List<ScheduleEvent>) {
        val now = LocalDateTime.now()

        if (firstSync) {
            // 앱을 새로 켰다. 지난 실행의 예약과 지금 목록이 어긋났을 수 있어 전부 다시 건다
            workManager.cancelAllWorkByTag(TAG_ALL)
            scheduled.clear()
            firstSync = false
        }

        val current = events.filter { it.needsReminder }.associateBy { it.id }

        // 지워진 일정의 알림 취소
        (scheduled.keys - current.keys).forEach { id ->
            workManager.cancelAllWorkByTag(tagFor(id))
            scheduled.remove(id)
        }

        current.values.forEach { event ->
            // 알림 시점을 바꾼 것도 다시 걸어야 하므로 같이 본다
            val signature = "${event.title}|${event.startAt}|${event.place}|${event.timeSpecified}|${event.reminders.sorted()}"
            if (scheduled[event.id] == signature) return@forEach

            workManager.cancelAllWorkByTag(tagFor(event.id))
            ReminderPlan.of(event.startAt, now, event.timeSpecified, event.reminders).forEach { reminder ->
                val delay = Duration.between(now, reminder.at).toMillis().coerceAtLeast(0)
                val request = OneTimeWorkRequestBuilder<ReminderWorker>()
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .addTag(TAG_ALL)
                    .addTag(tagFor(event.id))
                    .setInputData(
                        workDataOf(
                            ReminderWorker.KEY_ID to event.id,
                            ReminderWorker.KEY_TITLE to event.title,
                            ReminderWorker.KEY_PLACE to event.place,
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
        const val TAG_ALL = "reminder"
    }
}
