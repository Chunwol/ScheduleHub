package com.moa.schedulehub.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.ActivitySource
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.LocalDateTime

/*
 * DB 구조는 docs/DB_SCHEMA.md 가 기준이다. Figma 화면에서 거꾸로 잡았다.
 *
 *   activities 1 ─< N events 1 ─< N event_reminders
 *   activities 1 ─< N sources ─< (events.sourceId)
 *
 * 삭제 규칙 (활동 삭제 시 "일정과 자료가 함께 삭제" 라는 Figma 문구 그대로):
 *   활동 지움   → 일정·자료 같이 지워짐 (CASCADE), 알림은 일정을 따라 지워짐
 *   자료 지움   → 일정은 남고 원본 연결만 끊김 (SET_NULL)
 *   일정 지움   → 알림만 지워짐. 자료는 남는다
 *
 * 주의: CASCADE 가 걸려 있으므로 활동·일정을 저장할 때 REPLACE 를 쓰면 안 된다.
 * REPLACE 는 "지우고 다시 넣기"라서 활동 정보를 고칠 때마다 하위 일정이 전부 지워진다.
 */

@Entity(
    tableName = "activities",
    indices = [Index("completedAt"), Index("category")],
)
internal data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** [Category.name]. 라벨이 아니다 */
    val category: String,
    val place: String?,
    val memo: String,
    /** null = 진행 중 */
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
    /** null = 활동 없이 "일정만 등록" 한 일정의 원본 */
    val activityId: Long?,
    val title: String,
    val imageUri: String?,
    /** OCR 로 읽은 글자 또는 붙여넣은 텍스트 */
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
    /** null = "일정만 등록" */
    val activityId: Long?,
    val sourceId: Long?,
    val title: String,
    /** [Category.name] */
    val category: String,
    /** 시작일은 필수다 (Figma 시작일 *). 날짜를 못 읽은 초안은 저장 전에 사용자가 채운다 */
    val startAt: LocalDateTime,
    val timeSpecified: Boolean,
    val endAt: LocalDateTime?,
    val endTimeSpecified: Boolean,
    val place: String?,
    val link: String?,
    val memo: String?,
    /** null = 미완료 */
    val completedAt: LocalDateTime?,
    val createdAt: LocalDateTime,
)

/** 일정 하나의 알림 한 줄. 일정 시작보다 [minutesBefore] 분 전 (0 = 일정 시간). 행이 없으면 알림 끔 */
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

// ---- 변환 -------------------------------------------------------------------------------------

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

/** 표시용 값(활동 이름, 원본 사진·글자)은 저장소가 합쳐 넣는다. 여기서는 일정 자기 칸만 옮긴다 */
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

/** @param startAt 저장하기 전에 널이 아님을 확인한 값 */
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
