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

    /** 새 활동이면 만들고, id 가 있으면 그 활동의 정보를 고친다. 하위 일정·자료는 그대로다 */
    suspend fun saveActivity(activity: ActivityFolder): Long

    /**
     * 진행 중 ↔ 완료. 완료로 바꾸면 **하위 일정도 모두 완료**된다 (Figma: "모든 일정도 완료 상태로 변경").
     * 진행 중으로 되돌릴 때는 활동만 되돌리고 일정의 완료는 그대로 둔다. 일정마다 사용자가 정한 것이라서다.
     */
    suspend fun setStatus(id: Long, status: ActivityStatus)

    /** 하위 일정·자료·알림이 함께 지워진다 (Figma: "모든 일정과 자료가 함께 삭제"). 되돌릴 수 없다 */
    suspend fun deleteActivity(id: Long)

    /** 새 원문과 연결 일정은 전부 저장되거나 전부 취소된다. id가 있는 일정은 확인한 변경분이다. */
    suspend fun saveImport(
        activity: ActivityFolder?,
        source: ActivitySource,
        events: List<ScheduleEvent>
    ): Long?
}

fun createWorkspaceRepository(context: Context): WorkspaceRepository =
    RoomWorkspaceRepository(ScheduleDatabase.get(context))

/**
 * 표시용 값을 합친다: 활동 이름·색·상태, 원본 사진·글자.
 *
 * 일정 테이블에는 이 값들이 없다. 활동 이름을 고치면 일정이 따라 바뀌어야 하고,
 * 포스터 한 장에서 일정이 다섯 개 나와도 원본은 한 곳에만 있어야 해서 읽을 때 합친다.
 */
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

/** 네 테이블을 한 트랜잭션에서 읽는다. 읽는 도중 다른 쓰기가 끼어들어 활동과 일정이 어긋나 보이지 않게 한다 */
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

/**
 * 일정 한 건을 저장한다. 반드시 트랜잭션 안에서 부른다.
 *
 * - 시작일이 없으면 저장하지 않는다 (Figma 시작일 *). 날짜를 못 읽은 초안은 사용자가 채워야 한다.
 * - 원본을 직접 지정하지 않았고 사진·글자가 있으면 자료를 하나 만들어 연결한다 (한 건짜리 등록 흐름).
 *   이미 자료에 연결된 일정은 그 연결을 그대로 둔다.
 * - 일정을 다른 활동으로 옮기면 원본 자료도 같은 활동으로 따라간다 ([keepSourceWithEvent]).
 * - 알림은 통째로 바꿔 넣는다.
 */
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

    // 완료한 활동에 미완료 일정이 생기면 활동을 진행 중으로 되돌린다. 그대로 두면 일정이 목록·달력·알림에서 숨는다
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

/**
 * 일정과 그 원본 자료가 같은 활동에 있게 맞춘다.
 *
 * 일정 수정에서 활동을 바꿨는데 자료를 옛 활동에 두면, 옛 활동을 지울 때 자료가 같이 지워져서
 * 옮긴 일정의 원본 사진이 사라진다. 그 자료를 이 일정만 쓰고 있으면 자료를 옮기고,
 * 다른 일정도 같이 쓰고 있으면 복사해서 이 일정만 새 자료에 연결한다.
 *
 * @return 일정이 가리켜야 할 자료. 없는 자료였으면 null
 */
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

    //중간 평가 후 수정한 파트:  큰 활동의 카테고리 변경 시 세부 일정도 함께 변경
    override suspend fun saveActivity(
        activity: ActivityFolder
    ): Long = db.withTransaction {

        require(activity.title.isNotBlank()) {
            "활동 이름을 입력해 주세요"
        }

        val row: ActivityEntity = activity.entity()

        // 수정: 새 활동 등록 기능 복구
        if (activity.id == 0L) {
            dao.insertActivity(row)
        } else {

            //중간 평가 후 수정한 파트: 변경 전 활동 정보를 확인
            val oldActivity = dao.activities()
                .firstOrNull { it.id == activity.id }
                ?.model()

            require(oldActivity != null) {
                "활동을 찾을 수 없습니다"
            }

            require(dao.updateActivity(row) > 0) {
                "활동을 찾을 수 없습니다"
            }

            //중간 평가 후 수정한 파트: 상위 활동의 카테고리가 변경된 경우에만 실행
            if (oldActivity.category != activity.category) {

                // 중간 평가 후 수정한 파트: 현재 활동에 속한 세부 일정만 조회
                val events = db.readWorkspace().events.filter {
                    it.activityId == activity.id
                }

                // 중간 평가 후 수정한 파트: 모든 세부 일정의 카테고리를 상위 활동과 동일하게 변경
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

    // 수정: 잘못된 위치에 있던 상태 변경 함수를 복구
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

    // 수정: 중복된 saveImport 함수 제거 후 기존 저장 기능 복구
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

        // 직접 입력한 일정처럼 원본이 없으면 빈 자료를 만들지 않는다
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
                // 방금 넣은 원문이 있으면 그쪽에, 없으면 원래 연결을 유지한다
                sourceId = sourceId ?: original?.sourceId,
            )
        }

        activityId
    }
}
