package com.moa.schedulehub.core.model

import java.time.LocalDateTime
import java.time.LocalTime

data class ScheduleEvent(
    val id: Long = 0L,
    val title: String,

    val startAt: LocalDateTime? = null,
    val endAt: LocalDateTime? = null,
    val place: String? = null,
    val memo: String? = null,
    val category: Category = Category.ETC,

    val completedAt: LocalDateTime? = null,

    val link: String? = null,

    val imageUri: String? = null,

    val sourceText: String? = null,
    val createdAt: LocalDateTime = LocalDateTime.now(),
    val activityId: Long? = null,
    val sourceId: Long? = null,

    val timeSpecified: Boolean = startAt?.toLocalTime()?.let { it != LocalTime.MIDNIGHT } ?: false,

    val endTimeSpecified: Boolean = endAt?.toLocalTime()?.let { it != LocalTime.MIDNIGHT && it != END_OF_DAY } ?: false,

    val reminders: List<Int> = DEFAULT_REMINDERS,

    val activityTitle: String? = null,
    val activityColor: String? = null,
    val activityStatus: ActivityStatus? = null,
) {
    val status: EventStatus get() = if (completedAt != null) EventStatus.COMPLETED else EventStatus.ACTIVE
    val isVisible: Boolean get() = activityStatus == null || activityStatus == ActivityStatus.ACTIVE
    val needsReminder: Boolean get() = isVisible && status == EventStatus.ACTIVE
    val hasDate: Boolean get() = startAt != null
    val hasLink: Boolean get() = !link.isNullOrBlank()

    companion object {

        val DEFAULT_REMINDERS: List<Int> = listOf(1440, 60)
        private val END_OF_DAY: LocalTime = LocalTime.of(23, 59)
    }
}

fun ScheduleEvent.withStatus(status: EventStatus, now: LocalDateTime = LocalDateTime.now()): ScheduleEvent =
    copy(completedAt = if (status == EventStatus.COMPLETED) completedAt ?: now else null)

enum class Category(val label: String, val color: String) {
    CONTEST("공모전", "#5577C5"),
    COMPETITION("대회", "#B78024"),
    EMPLOYMENT("취업", "#087F8C"),
    SCHOOL("학교생활", "#8A72B4"),
    CLUB("동아리", "#C0587A"),
    ETC("기타", "#617385"),
    ;

    val isContestLike: Boolean get() = this == CONTEST || this == COMPETITION

    companion object {

        fun parse(value: String?): Category? {
            val key = value?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) || it.label == key }
                ?: ALIASES[key]
        }

        fun fromLabel(label: String?): Category = parse(label) ?: ETC

        private val ALIASES = mapOf(
            "학교활동" to SCHOOL, "특강" to SCHOOL, "학사" to SCHOOL,
            "봉사" to ETC, "문화" to ETC,
        )
    }
}

enum class EventStatus(val label: String) {
    ACTIVE("미완료"),
    COMPLETED("완료"),
}

data class ExtractedEvent(
    val title: String? = null,
    val startAt: LocalDateTime? = null,
    val endAt: LocalDateTime? = null,
    val place: String? = null,
    val category: Category = Category.ETC,

    val link: String? = null,

    val summary: String? = null,

    val confidence: Float = 0f,

    val source: Source = Source.NONE,

    val timeSpecified: Boolean? = null,
    val role: ScheduleRole = ScheduleRole.UNKNOWN,

    val evidenceText: String? = null,

    val needsReview: Boolean = false,

    val dateInherited: Boolean = false,
) {
    enum class Source { NONE, REGEX, LLM }

    val isEmpty: Boolean
        get() = title.isNullOrBlank() && startAt == null && place.isNullOrBlank()
}

enum class ScheduleRole { APPLICATION, SUBMISSION, ANNOUNCEMENT, REVIEW, INTERVIEW, EDUCATION, EVENT, NOTICE, UNKNOWN }

enum class ActivityStatus(val label: String) { ACTIVE("진행 중"), COMPLETED("완료") }

data class ActivityFolder(
    val id: Long = 0,
    val title: String,
    val category: Category = Category.ETC,
    val place: String? = null,
    val memo: String = "",
    val completedAt: LocalDateTime? = null,
    val createdAt: LocalDateTime = LocalDateTime.now(),
) {
    val status: ActivityStatus get() = if (completedAt != null) ActivityStatus.COMPLETED else ActivityStatus.ACTIVE

    val color: String get() = category.color
}

enum class SourceKind { IMAGE, TEXT, FILE }

data class ActivitySource(
    val id: Long = 0,
    val activityId: Long? = null,
    val title: String,
    val imageUri: String? = null,
    val text: String = "",
    val summary: String = "",
    val link: String? = null,
    val createdAt: LocalDateTime = LocalDateTime.now(),
    val attachmentUri: String? = null,
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
) {

    val kind: SourceKind
        get() = when {
            attachmentUri != null -> SourceKind.FILE
            imageUri != null -> SourceKind.IMAGE
            else -> SourceKind.TEXT
        }

    val hasContent: Boolean
        get() = text.isNotBlank() || imageUri != null || attachmentUri != null
}

data class Workspace(
    val activities: List<ActivityFolder> = emptyList(),
    val events: List<ScheduleEvent> = emptyList(),
    val sources: List<ActivitySource> = emptyList(),
) {
    fun eventsFor(id: Long) = events.filter { it.activityId == id }
    fun sourcesFor(id: Long) = sources.filter { it.activityId == id }
}

fun ActivityFolder.withStatus(status: ActivityStatus, now: LocalDateTime = LocalDateTime.now()): ActivityFolder =
    copy(completedAt = if (status == ActivityStatus.COMPLETED) completedAt ?: now else null)
