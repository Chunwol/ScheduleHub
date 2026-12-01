package com.moa.schedulehub.core.data

import android.content.Context
import androidx.room.withTransaction
import com.moa.schedulehub.core.data.db.ScheduleDatabase
import com.moa.schedulehub.core.model.ScheduleEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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

    /**
     * 일정 한 건과 그 알림을 저장한다. **시작일이 없으면 [IllegalArgumentException]** 을 던진다.
     * 자세한 규칙은 [writeEvent] 참고.
     */
    suspend fun save(event: ScheduleEvent): Long

    /** 알림은 함께 지워지고 원본 자료는 남는다 */
    suspend fun delete(id: Long)
}

/**
 * 바깥 모듈은 Room 을 모르게 한다. 이 함수만 호출하면 된다.
 * (Room 타입이 공개 시그니처에 나오면 쓰는 쪽도 Room 의존이 필요해진다)
 */
fun createEventRepository(context: Context): EventRepository =
    RoomEventRepository(ScheduleDatabase.get(context))

internal class RoomEventRepository(private val db: ScheduleDatabase) : EventRepository {
    private val workspace = RoomWorkspaceRepository(db)

    override fun observeAll(): Flow<List<ScheduleEvent>> = workspace.observe().map { it.events }

    override fun observe(id: Long): Flow<ScheduleEvent?> =
        observeAll().map { it.firstOrNull { event -> event.id == id } }

    override suspend fun all(): List<ScheduleEvent> = workspace.snapshot().events

    override suspend fun find(id: Long): ScheduleEvent? = all().firstOrNull { it.id == id }

    override suspend fun save(event: ScheduleEvent): Long = db.withTransaction { db.writeEvent(event) }

    override suspend fun delete(id: Long) = db.eventDao().deleteById(id)
}
