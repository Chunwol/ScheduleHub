package com.moa.schedulehub.core.data

import android.content.Context
import androidx.room.withTransaction
import com.moa.schedulehub.core.data.db.ActivityEntity
import com.moa.schedulehub.core.data.db.ReminderEntity
import com.moa.schedulehub.core.data.db.ScheduleDatabase
import com.moa.schedulehub.core.data.db.entity
import com.moa.schedulehub.core.data.db.model
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.ActivitySource
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.Workspace
import com.moa.schedulehub.core.model.EventRules
import com.moa.schedulehub.core.model.EventValidation
import com.moa.schedulehub.core.model.ReminderOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime

interface WorkspaceRepository {
    fun observe(): Flow<Workspace>
    suspend fun snapshot(): Workspace

    suspend fun saveActivity(activity: ActivityFolder): Long

    suspend fun setStatus(id: Long, status: ActivityStatus)

    suspend fun deleteActivity(id: Long)

    suspend fun saveImport(
        activity: ActivityFolder?,
        source: ActivitySource,
        events: List<ScheduleEvent>
    ): Long?
}

fun createWorkspaceRepository(context: Context): WorkspaceRepository =
    RoomWorkspaceRepository(ScheduleDatabase.get(context))

internal fun attach(
    events: List<ScheduleEvent>,
    activities: List<ActivityFolder>,
    sources: List<ActivitySource>,
): List<ScheduleEvent> {
    val activityById = activities.associateBy { it.id }
    val sourceById = sources.associateBy { it.id }

    return events.map { event ->
        val activity = activityById[event.activityId]
        val source = sourceById[event.sourceId]

        event.copy(
            activityTitle = activity?.title,
            activityColor = activity?.color,
            activityStatus = activity?.status,
            imageUri = source?.imageUri,
            sourceText = source?.text?.takeIf { it.isNotBlank() },
        )
    }
}

internal suspend fun ScheduleDatabase.readWorkspace(): Workspace =
    withTransaction {
        val activities = activityDao().activities().map { it.model() }
        val sources = activityDao().sources().map { it.model() }

        val reminders = eventDao().reminders().groupBy(
            { it.eventId },
            { it.minutesBefore }
        )

        val events = eventDao().getAll().map {
            it.model(reminders[it.id].orEmpty())
        }

        Workspace(
            activities,
            attach(events, activities, sources),
            sources
        )
    }

internal suspend fun ScheduleDatabase.writeEvent(
    event: ScheduleEvent,
    sourceId: Long? = event.sourceId
): Long {
    require(event.title.isNotBlank()) {
        "일정 이름을 입력해 주세요"
    }

    val start = requireNotNull(event.startAt) {
        "시작일을 입력해 주세요"
    }

    require(EventRules.validate(event) !is EventValidation.Invalid) {
        "종료 일시를 확인해 주세요"
    }

    event.activityId?.let {
        require(activityDao().exists(it)) {
            "활동을 찾을 수 없습니다"
        }
    }

    val linkedSource = (sourceId ?: createSourceFor(event))?.let {
        keepSourceWithEvent(it, event.id, event.activityId)
    }

    val row = event.entity(start, linkedSource)

    val id = if (event.id == 0L) {
        eventDao().insert(row)
    } else {
        require(eventDao().update(row) > 0) {
            "일정을 찾을 수 없습니다"
        }
        event.id
    }

    if (event.activityId != null && event.completedAt == null) {
        activityDao().setCompletedAt(event.activityId!!, null)
    }

    eventDao().clearReminders(id)

    eventDao().insertReminders(
        ReminderOptions.normalize(event.reminders).map {
            ReminderEntity(id, it)
        }
    )

    return id
}

private suspend fun ScheduleDatabase.keepSourceWithEvent(
    sourceId: Long,
    eventId: Long,
    activityId: Long?
): Long? {
    val source = activityDao().findSource(sourceId) ?: return null

    if (source.activityId == activityId) return sourceId

    if (eventDao().countOthersUsing(sourceId, eventId) == 0) {
        activityDao().moveSource(sourceId, activityId)
        return sourceId
    }

    return activityDao().insertSource(
        source.copy(id = 0, activityId = activityId)
    )
}

private suspend fun ScheduleDatabase.createSourceFor(
    event: ScheduleEvent
): Long? {
    if (
        event.imageUri == null &&
        event.sourceText.isNullOrBlank()
    ) return null

    return activityDao().insertSource(
        ActivitySource(
            activityId = event.activityId,
            title = event.title,
            imageUri = event.imageUri,
            text = event.sourceText.orEmpty(),
            link = event.link,
        ).entity()
    )
}

internal class RoomWorkspaceRepository(
    private val db: ScheduleDatabase
) : WorkspaceRepository {

    private val dao = db.activityDao()

    override fun observe(): Flow<Workspace> =
        dao.changes().map { snapshot() }

    override suspend fun snapshot(): Workspace =
        db.readWorkspace()

    override suspend fun saveActivity(
        activity: ActivityFolder
    ): Long = db.withTransaction {

        require(activity.title.isNotBlank()) {
            "활동 이름을 입력해 주세요"
        }

        val row: ActivityEntity = activity.entity()

        if (activity.id == 0L) {
            dao.insertActivity(row)
        } else {

            val oldActivity = dao.activities()
                .firstOrNull { it.id == activity.id }
                ?.model()

            require(oldActivity != null) {
                "활동을 찾을 수 없습니다"
            }

            require(dao.updateActivity(row) > 0) {
                "활동을 찾을 수 없습니다"
            }

            if (oldActivity.category != activity.category) {

                val events = db.readWorkspace().events.filter {
                    it.activityId == activity.id
                }

                events.forEach { event ->
                    db.writeEvent(
                        event.copy(
                            category = activity.category
                        )
                    )
                }
            }

            activity.id
        }
    }

    override suspend fun setStatus(
        id: Long,
        status: ActivityStatus
    ) = db.withTransaction {

        require(dao.exists(id)) {
            "활동을 찾을 수 없습니다"
        }

        when (status) {
            ActivityStatus.COMPLETED -> {
                val now = LocalDateTime.now()
                dao.setCompletedAt(id, now)
                db.eventDao().completeAllOf(id, now)
            }

            ActivityStatus.ACTIVE -> {
                dao.setCompletedAt(id, null)
            }
        }
    }

    override suspend fun deleteActivity(id: Long) =
        dao.deleteActivity(id)

    override suspend fun saveImport(
        activity: ActivityFolder?,
        source: ActivitySource,
        events: List<ScheduleEvent>,
    ): Long? = db.withTransaction {

        require(source.hasContent || events.isNotEmpty()) {
            "자료를 추가해 주세요"
        }

        val activityId = activity?.let {
            if (it.id == 0L) {
                saveActivity(it)
            } else {
                require(dao.exists(it.id)) {
                    "활동을 찾을 수 없습니다"
                }
                it.id
            }
        }

        val sourceId = source.takeIf { it.hasContent }
            ?.let {
                dao.insertSource(
                    it.copy(
                        id = 0,
                        activityId = activityId
                    ).entity()
                )
            }

        events.forEach { draft ->
            val original = if (draft.id != 0L) {
                db.eventDao().findById(draft.id)
            } else {
                null
            }

            if (draft.id != 0L) {
                require(
                    original != null &&
                            original.activityId == activityId
                ) {
                    "변경할 일정을 다시 확인해 주세요"
                }
            }

            db.writeEvent(
                draft.copy(
                    activityId = activityId,
                    createdAt = original?.createdAt ?: draft.createdAt,
                    completedAt = original?.completedAt,
                ),

                sourceId = sourceId ?: original?.sourceId,
            )
        }

        activityId
    }
}
