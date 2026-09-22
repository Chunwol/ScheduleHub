package com.moa.schedulehub.core.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
internal interface EventDao {

    /** 날짜 있는 것 먼저 다가오는 순, 날짜 없는 것은 뒤로 */
    @Query(
        """
        SELECT * FROM events
        ORDER BY
            CASE WHEN startAt IS NULL THEN 1 ELSE 0 END,
            startAt ASC,
            createdAt DESC
        """
    )
    fun observeAll(): Flow<List<EventEntity>>

    /** 한 번만 읽을 때 (위젯, 중복 확인) */
    @Query(
        """
        SELECT * FROM events
        ORDER BY
            CASE WHEN startAt IS NULL THEN 1 ELSE 0 END,
            startAt ASC,
            createdAt DESC
        """
    )
    suspend fun getAll(): List<EventEntity>

    @Query("SELECT * FROM events WHERE id = :id")
    fun observeById(id: Long): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun findById(id: Long): EventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: EventEntity): Long

    @Update
    suspend fun update(event: EventEntity)

    @Delete
    suspend fun delete(event: EventEntity)

    @Query("DELETE FROM events WHERE id = :id")
    suspend fun deleteById(id: Long)
}
