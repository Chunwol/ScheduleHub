package com.moa.schedulehub.core.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.Migration
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.ActivitySource
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow

internal class Converters {
    @TypeConverter
    fun fromDateTime(value: LocalDateTime?): String? = value?.format(FORMATTER)

    @TypeConverter
    fun toDateTime(value: String?): LocalDateTime? =
        value?.takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it, FORMATTER) }

    private companion object {
        val FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME
    }
}

@Database(
    entities = [ActivityEntity::class, SourceEntity::class, EventEntity::class, ReminderEntity::class],
    version = 6,
    exportSchema = true,
)
@TypeConverters(Converters::class)
internal abstract class ScheduleDatabase : RoomDatabase() {

    abstract fun eventDao(): EventDao
    abstract fun activityDao(): ActivityDao

    companion object {
        @Volatile
        private var instance: ScheduleDatabase? = null

        fun get(context: Context): ScheduleDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ScheduleDatabase::class.java,
                "schedule.db",
            )

                .addMigrations(*ALL_MIGRATIONS)

                .fallbackToDestructiveMigrationFrom(1, 2, 3, 4, 5)

                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
                .also { instance = it }
        }
    }
}

@Entity(
    tableName = "activities",
    indices = [Index("completedAt"), Index("category")],
)
internal data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,

    val category: String,
    val place: String?,
    val memo: String,

    val completedAt: LocalDateTime?,
    val createdAt: LocalDateTime,
)

@Entity(
    tableName = "sources",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("activityId")],
)
internal data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,

    val activityId: Long?,
    val title: String,
    val imageUri: String?,

    val text: String,
    val summary: String,
    val link: String?,
    val createdAt: LocalDateTime,
    val attachmentUri: String?,
    val attachmentName: String?,
    val attachmentMime: String?,
)

@Entity(
    tableName = "events",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = SourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("activityId"), Index("sourceId"), Index("startAt"), Index("completedAt"), Index("category")],
)
internal data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,

    val activityId: Long?,
    val sourceId: Long?,
    val title: String,

    val category: String,

    val startAt: LocalDateTime,
    val timeSpecified: Boolean,
    val endAt: LocalDateTime?,
    val endTimeSpecified: Boolean,
    val place: String?,
    val link: String?,
    val memo: String?,

    val completedAt: LocalDateTime?,
    val createdAt: LocalDateTime,
)

@Entity(
    tableName = "event_reminders",
    primaryKeys = ["eventId", "minutesBefore"],
    foreignKeys = [
        ForeignKey(
            entity = EventEntity::class,
            parentColumns = ["id"],
            childColumns = ["eventId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class ReminderEntity(
    val eventId: Long,
    val minutesBefore: Int,
)

internal fun ActivityEntity.model() = ActivityFolder(
    id = id,
    title = title,
    category = Category.fromLabel(category),
    place = place,
    memo = memo,
    completedAt = completedAt,
    createdAt = createdAt,
)

internal fun ActivityFolder.entity() = ActivityEntity(
    id = id,
    title = title,
    category = category.name,
    place = place,
    memo = memo,
    completedAt = completedAt,
    createdAt = createdAt,
)

internal fun SourceEntity.model() = ActivitySource(
    id = id,
    activityId = activityId,
    title = title,
    imageUri = imageUri,
    text = text,
    summary = summary,
    link = link,
    createdAt = createdAt,
    attachmentUri = attachmentUri,
    attachmentName = attachmentName,
    attachmentMime = attachmentMime,
)

internal fun ActivitySource.entity() = SourceEntity(
    id = id,
    activityId = activityId,
    title = title,
    imageUri = imageUri,
    text = text,
    summary = summary,
    link = link,
    createdAt = createdAt,
    attachmentUri = attachmentUri,
    attachmentName = attachmentName,
    attachmentMime = attachmentMime,
)

internal fun EventEntity.model(reminders: List<Int>) = ScheduleEvent(
    id = id,
    title = title,
    startAt = startAt,
    endAt = endAt,
    place = place,
    memo = memo,
    category = Category.fromLabel(category),
    completedAt = completedAt,
    link = link,
    createdAt = createdAt,
    activityId = activityId,
    sourceId = sourceId,
    timeSpecified = timeSpecified,
    endTimeSpecified = endTimeSpecified,
    reminders = reminders,
)

internal fun ScheduleEvent.entity(startAt: LocalDateTime, sourceId: Long?) = EventEntity(
    id = id,
    activityId = activityId,
    sourceId = sourceId,
    title = title,
    category = category.name,
    startAt = startAt,
    timeSpecified = timeSpecified,
    endAt = endAt,
    endTimeSpecified = endTimeSpecified,
    place = place,
    link = link,
    memo = memo,
    completedAt = completedAt,
    createdAt = createdAt,
)

@Dao
internal interface ActivityDao {

    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    suspend fun activities(): List<ActivityEntity>

    @Query("SELECT * FROM sources ORDER BY createdAt DESC")
    suspend fun sources(): List<SourceEntity>

    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    fun observeActivities(): Flow<List<ActivityEntity>>

    @Query(
        "SELECT id FROM activities UNION ALL SELECT id FROM sources " +
            "UNION ALL SELECT id FROM events UNION ALL SELECT eventId FROM event_reminders"
    )
    fun changes(): Flow<List<Long>>

    @Query("SELECT EXISTS(SELECT 1 FROM activities WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Insert
    suspend fun insertActivity(value: ActivityEntity): Long

    @Update
    suspend fun updateActivity(value: ActivityEntity): Int

    @Insert
    suspend fun insertSource(value: SourceEntity): Long

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun findSource(id: Long): SourceEntity?

    @Query("UPDATE sources SET activityId = :activityId WHERE id = :id")
    suspend fun moveSource(id: Long, activityId: Long?)

    @Query("UPDATE activities SET completedAt = :at WHERE id = :id AND (:at IS NULL OR completedAt IS NULL)")
    suspend fun setCompletedAt(id: Long, at: LocalDateTime?)

    @Query("DELETE FROM activities WHERE id = :id")
    suspend fun deleteActivity(id: Long)
}

@Dao
internal interface EventDao {

    @Query("SELECT * FROM events ORDER BY startAt ASC, createdAt DESC")
    fun observeAll(): Flow<List<EventEntity>>

    @Query("SELECT * FROM events ORDER BY startAt ASC, createdAt DESC")
    suspend fun getAll(): List<EventEntity>

    @Query("SELECT * FROM events WHERE id = :id")
    fun observeById(id: Long): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun findById(id: Long): EventEntity?

    @Insert
    suspend fun insert(event: EventEntity): Long

    @Update
    suspend fun update(event: EventEntity): Int

    @Query("DELETE FROM events WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE events SET completedAt = :at WHERE activityId = :activityId AND completedAt IS NULL")
    suspend fun completeAllOf(activityId: Long, at: LocalDateTime)

    @Query("SELECT COUNT(*) FROM events WHERE sourceId = :sourceId AND id != :exceptEventId")
    suspend fun countOthersUsing(sourceId: Long, exceptEventId: Long): Int

    @Query("SELECT * FROM event_reminders ORDER BY eventId ASC, minutesBefore DESC")
    suspend fun reminders(): List<ReminderEntity>

    @Query("DELETE FROM event_reminders WHERE eventId = :eventId")
    suspend fun clearReminders(eventId: Long)

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertReminders(rows: List<ReminderEntity>)
}

internal val ALL_MIGRATIONS: Array<Migration> = emptyArray()
