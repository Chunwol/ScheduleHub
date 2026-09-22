package com.moa.schedulehub.core.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import com.moa.schedulehub.core.model.*
import java.time.LocalDateTime

@Entity(tableName = "activities")
internal data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String, val kind: String, val status: String,
    val description: String, val color: String, val createdAt: LocalDateTime,
)

@Entity(tableName = "sources")
internal data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val activityId: Long?, val title: String, val imageUri: String?,
    val text: String, val summary: String, val link: String?, val createdAt: LocalDateTime,
    val attachmentUri: String? = null, val attachmentName: String? = null, val attachmentMime: String? = null,
)

internal fun ActivityEntity.model() = ActivityFolder(id, title, ActivityKind.valueOf(kind), ActivityStatus.valueOf(status), description, color, createdAt)
internal fun ActivityFolder.entity() = ActivityEntity(id, title, kind.name, status.name, description, color, createdAt)
internal fun SourceEntity.model() = ActivitySource(id, activityId, title, imageUri, text, summary, link, createdAt, attachmentUri, attachmentName, attachmentMime)
internal fun ActivitySource.entity() = SourceEntity(id, activityId, title, imageUri, text, summary, link, createdAt, attachmentUri, attachmentName, attachmentMime)

@Dao
internal interface ActivityDao {
    @Query("SELECT * FROM activities ORDER BY createdAt DESC") suspend fun activities(): List<ActivityEntity>
    @Query("SELECT * FROM sources ORDER BY createdAt DESC") suspend fun sources(): List<SourceEntity>
    @Query("SELECT * FROM activities ORDER BY createdAt DESC") fun observeActivities(): Flow<List<ActivityEntity>>
    // 세 테이블 중 어느 것이 바뀌어도 한 트랜잭션으로 새 스냅샷을 읽는다.
    @Query("SELECT id FROM activities UNION ALL SELECT id FROM sources UNION ALL SELECT id FROM events")
    fun changes(): Flow<List<Long>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveActivity(value: ActivityEntity): Long
    @Insert suspend fun saveSource(value: SourceEntity): Long
    @Query("UPDATE activities SET status = :status WHERE id = :id") suspend fun status(id: Long, status: String)
}
