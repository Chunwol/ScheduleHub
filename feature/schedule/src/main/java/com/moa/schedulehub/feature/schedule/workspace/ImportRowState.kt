package com.moa.schedulehub.feature.schedule.workspace

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ReminderOptions
import com.moa.schedulehub.core.model.ScheduleEvent
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/** 작성 중인 일정의 화면 재생성용 저장값. */
internal object ImportRowState {
    fun write(row: ImportRow) = JSONObject().apply {
        val event = row.event
        put("id", event.id)
        put("title", event.title)
        put("start", event.startAt?.toString())
        put("end", event.endAt?.toString())
        put("timed", event.timeSpecified)
        put("endTimed", event.endTimeSpecified)
        put("category", event.category.name)
        put("place", event.place)
        put("memo", event.memo)
        put("link", event.link)
        put("activityId", event.activityId)
        put("sourceId", event.sourceId)
        put("created", event.createdAt.toString())
        put("completed", event.completedAt?.toString())
        put("imageUri", event.imageUri)
        put("sourceText", event.sourceText)
        put("reminders", JSONArray(event.reminders))
        put("selected", row.selected)
    }

    fun read(row: JSONObject): ImportRow {
        fun text(key: String) = row.optString(key).takeUnless { it.isBlank() || it == "null" }
        val event = ScheduleEvent(
            id = row.optLong("id"), title = row.optString("title"),
            startAt = text("start")?.let(LocalDateTime::parse),
            endAt = text("end")?.let(LocalDateTime::parse),
            category = Category.parse(text("category")) ?: Category.ETC,
            place = text("place"), memo = text("memo"), link = text("link"),
            activityId = text("activityId")?.toLong(), sourceId = text("sourceId")?.toLong(),
            createdAt = text("created")?.let(LocalDateTime::parse) ?: LocalDateTime.now(),
            completedAt = text("completed")?.let(LocalDateTime::parse),
            imageUri = text("imageUri"), sourceText = text("sourceText"),
        )
        val reminders = row.optJSONArray("reminders")?.let { values ->
            ReminderOptions.normalize((0 until values.length()).map { values.getInt(it) })
        } ?: ScheduleEvent.DEFAULT_REMINDERS
        return ImportRow(event.copy(
            timeSpecified = row.optBoolean("timed", event.timeSpecified),
            endTimeSpecified = row.optBoolean("endTimed", event.endTimeSpecified),
            reminders = reminders,
        ), selected = row.optBoolean("selected", true), edited = true)
    }
}
