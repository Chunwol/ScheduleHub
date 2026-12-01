package com.moa.schedulehub.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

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

/**
 * v6: Figma 기준으로 새로 잡은 구조 (docs/DB_SCHEMA.md).
 * v5 이하는 이관하지 않고 비운다. Starter 앱은 어떤 기기에도 설치된 적이 없어서 옮길 데이터가 없다.
 */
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
                // v6 부터는 버전을 올릴 때 사용자가 모아 둔 일정을 지우지 않는다. 마이그레이션은 Migrations.kt 에 모은다
                .addMigrations(*ALL_MIGRATIONS)
                // v5 이하는 Figma 기준 재설계 이전의 구조라 옮기지 않는다. **이 목록에 새 버전을 더하지 말 것**
                .fallbackToDestructiveMigrationFrom(1, 2, 3, 4, 5)
                // 앱을 옛 버전으로 되돌려 설치한 경우만 어쩔 수 없이 비운다
                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
                .also { instance = it }
        }
    }
}
