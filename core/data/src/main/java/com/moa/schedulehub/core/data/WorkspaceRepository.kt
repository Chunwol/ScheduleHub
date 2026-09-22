package com.moa.schedulehub.core.data

import android.content.Context
import androidx.room.withTransaction
import com.moa.schedulehub.core.data.db.*
import com.moa.schedulehub.core.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface WorkspaceRepository {
    fun observe(): Flow<Workspace>
    suspend fun snapshot(): Workspace
    suspend fun saveActivity(activity: ActivityFolder): Long
    suspend fun setStatus(id: Long, status: ActivityStatus)
    /** 새 원문과 연결 일정은 전부 저장되거나 전부 취소된다. id가 있는 일정은 확인한 변경분이다. */
    suspend fun saveImport(activity: ActivityFolder?, source: ActivitySource, events: List<ScheduleEvent>): Long?
}

fun createWorkspaceRepository(context: Context): WorkspaceRepository = RoomWorkspaceRepository(ScheduleDatabase.get(context))

internal fun attachActivity(events: List<ScheduleEvent>, activities: List<ActivityFolder>): List<ScheduleEvent> {
    val byId = activities.associateBy { it.id }
    return events.map { event ->
        val activity = byId[event.activityId]
        event.copy(activityTitle = activity?.title, activityColor = activity?.color, activityStatus = activity?.status)
    }
}

internal class RoomWorkspaceRepository(private val db: ScheduleDatabase) : WorkspaceRepository {
    private val dao = db.activityDao()
    override fun observe(): Flow<Workspace> = dao.changes().map { snapshot() }
    override suspend fun snapshot(): Workspace = db.withTransaction {
        val activities = dao.activities().map { it.model() }
        Workspace(activities, attachActivity(db.eventDao().getAll().map { it.toModel() }, activities), dao.sources().map { it.model() })
    }
    override suspend fun saveActivity(activity: ActivityFolder): Long {
        require(activity.title.isNotBlank()) { "활동 이름을 입력해 주세요" }
        return dao.saveActivity(activity.entity())
    }
    override suspend fun setStatus(id: Long, status: ActivityStatus) = dao.status(id, status.name)
    override suspend fun saveImport(activity: ActivityFolder?, source: ActivitySource, events: List<ScheduleEvent>): Long? = db.withTransaction {
        require(source.text.isNotBlank() || source.imageUri != null || source.attachmentUri != null || events.isNotEmpty()) { "자료를 추가해 주세요" }
        val activityId = activity?.let { if (it.id == 0L) saveActivity(it) else {
            require(dao.activities().any { row -> row.id == it.id }) { "활동을 찾을 수 없습니다" }; it.id
        } }
        val sourceId = dao.saveSource(source.copy(id = 0, activityId = activityId).entity())
        events.forEach { draft ->
            require(draft.title.isNotBlank()) { "일정 이름을 입력해 주세요" }
            val end = draft.endAt
            val start = draft.startAt
            require(end == null || (start != null && !end.isBefore(start))) { "종료 일시를 확인해 주세요" }
            val original = if (draft.id != 0L) db.eventDao().findById(draft.id)?.toModel() else null
            if (draft.id != 0L) require(original != null && original.activityId == activityId) { "변경할 일정을 다시 확인해 주세요" }
            val event = draft.copy(activityId = activityId, sourceId = sourceId,
                imageUri = source.imageUri ?: original?.imageUri,
                sourceText = source.text, createdAt = original?.createdAt ?: draft.createdAt,
                status = original?.status ?: draft.status)
            if (event.id == 0L) db.eventDao().insert(event.toEntity()) else db.eventDao().update(event.toEntity())
        }
        activityId
    }
}
