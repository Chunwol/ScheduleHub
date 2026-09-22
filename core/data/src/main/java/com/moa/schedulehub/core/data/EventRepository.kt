package com.moa.schedulehub.core.data

import android.content.Context
import com.moa.schedulehub.core.data.db.EventDao
import com.moa.schedulehub.core.data.db.ScheduleDatabase
import com.moa.schedulehub.core.data.db.toEntity
import com.moa.schedulehub.core.data.db.toModel
import com.moa.schedulehub.core.data.db.model
import com.moa.schedulehub.core.model.ScheduleEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine

/**
 * 일정 저장소.
 *
 * 지금은 Room(기기 안)만 쓴다. 나중에 Firebase 를 붙이더라도
 * 화면 쪽은 이 인터페이스만 보고 있으므로 구현만 바꾸면 된다.
 */
interface EventRepository {
    fun observeAll(): Flow<List<ScheduleEvent>>

    /** 한 건만 지켜본다. 지워지면 null 이 온다 */
    fun observe(id: Long): Flow<ScheduleEvent?>

    /** 지켜볼 필요 없이 지금 목록만 필요할 때 (위젯, 중복 확인) */
    suspend fun all(): List<ScheduleEvent>

    suspend fun find(id: Long): ScheduleEvent?
    suspend fun save(event: ScheduleEvent): Long
    suspend fun delete(id: Long)
}

/**
 * 바깥 모듈은 Room 을 모르게 한다. 이 함수만 호출하면 된다.
 * (Room 타입이 공개 시그니처에 나오면 쓰는 쪽도 Room 의존이 필요해진다)
 */
fun createEventRepository(context: Context): EventRepository =
    RoomEventRepository(ScheduleDatabase.get(context))

internal class RoomEventRepository(private val db: ScheduleDatabase) : EventRepository {
    private val dao = db.eventDao()

    override fun observeAll(): Flow<List<ScheduleEvent>> =
        combine(dao.observeAll(), db.activityDao().observeActivities()) { events, activities ->
            attachActivity(events.map { it.toModel() }, activities.map { it.model() })
        }

    override fun observe(id: Long): Flow<ScheduleEvent?> =
        observeAll().map { it.firstOrNull { event -> event.id == id } }

    override suspend fun all(): List<ScheduleEvent> = RoomWorkspaceRepository(db).snapshot().events

    override suspend fun find(id: Long): ScheduleEvent? = all().firstOrNull { it.id == id }

    override suspend fun save(event: ScheduleEvent): Long =
        if (event.id == 0L) {
            dao.insert(event.toEntity())
        } else {
            dao.update(event.toEntity())
            event.id
        }

    override suspend fun delete(id: Long) = dao.deleteById(id)
}
