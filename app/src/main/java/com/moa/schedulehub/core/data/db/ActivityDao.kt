package com.moa.schedulehub.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime

/** 활동과 자료 */
@Dao
internal interface ActivityDao {

    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    suspend fun activities(): List<ActivityEntity>

    @Query("SELECT * FROM sources ORDER BY createdAt DESC")
    suspend fun sources(): List<SourceEntity>

    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    fun observeActivities(): Flow<List<ActivityEntity>>

    /**
     * 네 테이블 중 어느 것이 바뀌어도 값이 다시 나온다. 값 자체는 쓰지 않고 "바뀌었다" 신호로만 쓴다.
     * 새 스냅샷은 한 트랜잭션에서 따로 읽는다.
     */
    @Query(
        "SELECT id FROM activities UNION ALL SELECT id FROM sources " +
            "UNION ALL SELECT id FROM events UNION ALL SELECT eventId FROM event_reminders"
    )
    fun changes(): Flow<List<Long>>

    @Query("SELECT EXISTS(SELECT 1 FROM activities WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Insert
    suspend fun insertActivity(value: ActivityEntity): Long

    /** @return 바뀐 행 수. 0 이면 그 id 의 활동이 없다 */
    @Update
    suspend fun updateActivity(value: ActivityEntity): Int

    @Insert
    suspend fun insertSource(value: SourceEntity): Long

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun findSource(id: Long): SourceEntity?

    /** [activityId] 가 null 이면 어느 활동에도 속하지 않는 원본이 된다 */
    @Query("UPDATE sources SET activityId = :activityId WHERE id = :id")
    suspend fun moveSource(id: Long, activityId: Long?)

    /** 이미 완료한 활동이면 처음 완료한 시각을 지킨다. 다시 진행 중으로 돌릴 때는 [at] 에 null */
    @Query("UPDATE activities SET completedAt = :at WHERE id = :id AND (:at IS NULL OR completedAt IS NULL)")
    suspend fun setCompletedAt(id: Long, at: LocalDateTime?)

    /** 일정·자료·알림이 FK CASCADE 로 함께 지워진다 */
    @Query("DELETE FROM activities WHERE id = :id")
    suspend fun deleteActivity(id: Long)
}
