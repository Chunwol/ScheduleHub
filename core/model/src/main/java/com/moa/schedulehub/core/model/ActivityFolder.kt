package com.moa.schedulehub.core.model

import java.time.LocalDateTime

enum class ActivityKind(val label: String, val color: String) {
    CONTEST("공모전", "#5577C5"), COMPETITION("대회", "#B78024"),
    ASSIGNMENT("과제", "#8A72B4"), TEAM("팀플", "#087F8C"), OTHER("기타", "#617385");
    companion object {
        fun guess(text: String): ActivityKind = when {
            Regex("팀플|팀 프로젝트|팀프로젝트|팀 회의").containsMatchIn(text) -> TEAM
            Regex("과제|레포트|리포트").containsMatchIn(text) -> ASSIGNMENT
            "공모전" in text -> CONTEST
            Regex("대회|해커톤|경진").containsMatchIn(text) -> COMPETITION
            else -> OTHER
        }
    }
}

enum class ActivityStatus(val label: String) { ACTIVE("진행 중"), COMPLETED("완료"), STOPPED("참여 중단") }

data class ActivityFolder(
    val id: Long = 0,
    val title: String,
    val kind: ActivityKind = ActivityKind.OTHER,
    val status: ActivityStatus = ActivityStatus.ACTIVE,
    val description: String = "",
    val color: String = kind.color,
    val createdAt: LocalDateTime = LocalDateTime.now(),
)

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
)

data class Workspace(
    val activities: List<ActivityFolder> = emptyList(),
    val events: List<ScheduleEvent> = emptyList(),
    val sources: List<ActivitySource> = emptyList(),
) {
    fun eventsFor(id: Long) = events.filter { it.activityId == id }
    fun sourcesFor(id: Long) = sources.filter { it.activityId == id }
}
