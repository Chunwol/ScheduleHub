package com.moa.schedulehub.core.model

import java.time.LocalDateTime

/** 활동은 사용자가 "진행 중" 과 "진행 완료" 사이를 직접 옮긴다. Figma 에 다른 상태는 없다 */
enum class ActivityStatus(val label: String) { ACTIVE("진행 중"), COMPLETED("완료") }

/**
 * 활동: 일정과 자료를 묶는 상자. 예) 스마트앱 프로젝트 팀플.
 *
 * 분류는 일정과 같은 [Category] 를 쓴다.
 * 상태는 [completedAt] 하나로 표현한다. 값이 있으면 완료, 없으면 진행 중이다.
 * `status` 칸을 따로 두지 않는 건 둘이 서로 어긋나는 경우를 아예 없애려는 것이다.
 */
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

    /** 위젯 같은 곳에서 쓰는 표시 색. 저장하지 않고 분류에서 가져온다 */
    val color: String get() = category.color
}

/** 자료를 어떻게 넣었는지. 칸이 아니라 들어 있는 값으로 정해서 저장하지 않는다 */
enum class SourceKind { IMAGE, TEXT, FILE }

/**
 * 자료: 활동에 넣은 사진·텍스트·파일 하나 (Figma 의 "자료").
 * 한 자료에서 일정이 여러 개 나올 수 있고, 그 일정들은 [id] 로 이 자료를 가리킨다.
 */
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
    /** 파일 > 사진 > 텍스트 순. 사진을 읽은 글자(text)가 같이 있어도 사진으로 본다 */
    val kind: SourceKind
        get() = when {
            attachmentUri != null -> SourceKind.FILE
            imageUri != null -> SourceKind.IMAGE
            else -> SourceKind.TEXT
        }

    /** 저장할 만한 내용이 있는지. 직접 입력한 일정처럼 아무 원본이 없으면 자료를 만들지 않는다 */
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

/** 완료 여부를 바꾼 복사본. 이미 완료한 활동을 다시 완료로 바꿔도 처음 완료한 시각을 지킨다 */
fun ActivityFolder.withStatus(status: ActivityStatus, now: LocalDateTime = LocalDateTime.now()): ActivityFolder =
    copy(completedAt = if (status == ActivityStatus.COMPLETED) completedAt ?: now else null)
