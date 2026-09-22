package com.moa.schedulehub.feature.schedule.workspace

/** 자동 이름은 함께 갱신하고, 직접 쓴 이름은 추출 결과가 바뀌어도 유지한다. */
internal object ImportDraftNames {
    fun automatic(state: ImportState, extractedTitle: String): ImportState {
        val suggested = extractedTitle.ifBlank { state.document?.name ?: "추가한 자료" }
        val title = if (state.titleEdited) state.title else state.document?.name ?: suggested
        val activityTitle = when {
            state.activityTitleEdited -> state.activityTitle
            state.titleEdited && state.document == null && state.destination == Destination.NEW -> title
            else -> suggested
        }
        return state.copy(title = title, activityTitle = activityTitle)
    }

    fun sourceEdited(state: ImportState, value: String): ImportState {
        if (value == state.title) return state
        return state.copy(title = value, titleEdited = true,
            activityTitle = if (state.destination == Destination.NEW && !state.activityTitleEdited && state.document == null)
                value else state.activityTitle)
    }

    fun activityEdited(state: ImportState, value: String): ImportState =
        if (value == state.activityTitle) state else state.copy(activityTitle = value, activityTitleEdited = true)

    fun newSource(state: ImportState): ImportState = state.copy(
        title = "", titleEdited = false,
        activityTitle = if (state.activityTitleEdited) state.activityTitle else "",
    )
}
