package com.moa.schedulehub.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime

/**
 * 일정과 알림.
 *
 * 저장은 [insert] 와 [update] 로 나눈다. REPLACE 를 쓰지 않는 이유는 [EventEntity] 위의 설명 참고.
 */
@Dao
internal interface EventDao {

    /** 다가오는 순. 시작일이 필수라서 날짜 없는 일정은 없다 */
    @Query("SELECT * FROM events ORDER BY startAt ASC, createdAt DESC")
    fun observeAll(): Flow<List<EventEntity>>

    /** 한 번만 읽을 때 (위젯, 중복 확인) */
    @Query("SELECT * FROM events ORDER BY startAt ASC, createdAt DESC")
    suspend fun getAll(): List<EventEntity>

    @Query("SELECT * FROM events WHERE id = :id")
    fun observeById(id: Long): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun findById(id: Long): EventEntity?

    @Insert
    suspend fun insert(event: EventEntity): Long

    /** @return 바뀐 행 수. 0 이면 그 id 의 일정이 없다 */
    @Update
    suspend fun update(event: EventEntity): Int

    /** 알림은 FK CASCADE 로 같이 지워진다. 원본 자료는 남는다 */
    @Query("DELETE FROM events WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 활동을 완료할 때 아직 끝내지 않은 하위 일정을 함께 완료한다. 이미 완료한 일정의 시각은 건드리지 않는다 */
    @Query("UPDATE events SET completedAt = :at WHERE activityId = :activityId AND completedAt IS NULL")
    suspend fun completeAllOf(activityId: Long, at: LocalDateTime)

    /** 그 자료를 원본으로 쓰는 다른 일정 수. 일정을 다른 활동으로 옮길 때 자료를 옮길지 복사할지 정한다 */
    @Query("SELECT COUNT(*) FROM events WHERE sourceId = :sourceId AND id != :exceptEventId")
    suspend fun countOthersUsing(sourceId: Long, exceptEventId: Long): Int

    // ---- 알림 ----

    @Query("SELECT * FROM event_reminders ORDER BY eventId ASC, minutesBefore DESC")
    suspend fun reminders(): List<ReminderEntity>

    @Query("DELETE FROM event_reminders WHERE eventId = :eventId")
    suspend fun clearReminders(eventId: Long)

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertReminders(rows: List<ReminderEntity>)
}
