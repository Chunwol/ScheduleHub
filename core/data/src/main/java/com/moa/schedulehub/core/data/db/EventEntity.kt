package com.moa.schedulehub.core.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.LocalDateTime

@Entity(tableName = "events")
internal data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val startAt: LocalDateTime?,
    val endAt: LocalDateTime?,
    val place: String?,
    val memo: String?,
    val category: String,
    val status: String,
    val link: String?,
    val imageUri: String?,
    val sourceText: String?,
    val createdAt: LocalDateTime,
    val activityId: Long? = null,
    val sourceId: Long? = null,
    val timeSpecified: Boolean = false,
)

internal fun EventEntity.toModel() = ScheduleEvent(
    id = id,
    title = title,
    startAt = startAt,
    endAt = endAt,
    place = place,
    memo = memo,
    category = Category.fromLabel(category),
    status = EventStatus.fromName(status),
    link = link,
    imageUri = imageUri,
    sourceText = sourceText,
    createdAt = createdAt,
    activityId = activityId,
    sourceId = sourceId,
    timeSpecified = timeSpecified,
)

internal fun ScheduleEvent.toEntity() = EventEntity(
    id = id,
    title = title,
    startAt = startAt,
    endAt = endAt,
    place = place,
    memo = memo,
    category = category.label,
    status = status.name,
    link = link,
    imageUri = imageUri,
    sourceText = sourceText,
    createdAt = createdAt,
    activityId = activityId,
    sourceId = sourceId,
    timeSpecified = timeSpecified,
)
