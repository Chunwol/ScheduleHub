package com.moa.schedulehub.core.data

import android.content.Context
import androidx.room.withTransaction
import com.moa.schedulehub.core.data.db.ScheduleDatabase
import com.moa.schedulehub.core.model.ScheduleEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface EventRepository {
    fun observeAll(): Flow<List<ScheduleEvent>>

    fun observe(id: Long): Flow<ScheduleEvent?>

    suspend fun all(): List<ScheduleEvent>

    suspend fun find(id: Long): ScheduleEvent?

    suspend fun save(event: ScheduleEvent): Long

    suspend fun delete(id: Long)
}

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
