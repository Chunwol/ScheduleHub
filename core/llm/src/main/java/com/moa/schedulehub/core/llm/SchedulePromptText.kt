package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** 긴 원문은 일정 근거 문장 단위로 고른다. 중간을 자른 문장을 다음 문장과 붙이지 않는다. */
internal object SchedulePromptText {
    fun select(source: RecognizedText, today: LocalDate, limit: Int = 650): String {
        require(limit >= 0)
        if (source.text.length <= limit) return source.text
        val snippets = ScheduleLayout.lines(source,today)
            .map { ScheduleSentenceEvidence.expand(it, source, today) }
        val selected = sortedMapOf<Int, String>()
        fun add(index: Int) {
            val text = snippets[index]
            if (text.isBlank() || selected.values.any { text in it }) return
            val candidate = selected.toMutableMap().apply { put(index, text) }.toSortedMap()
            if (candidate.values.joinToString("\n---\n").length <= limit) selected[index] = text
        }
        // 일정을 먼저 담되 문장 뒷부분을 잘라 예산에 억지로 맞추지 않는다.
        snippets.indices.filter { KoreanDateParser.mentionedDates(snippets[it], today).isNotEmpty() }
            .forEach(::add)
        // 제목·장소는 앞줄과 명시된 장소 줄에서 보충한다. URL 나열은 일정 문장보다 뒤다.
        snippets.indices.filter { it < 3 || Regex("장소|위치").containsMatchIn(snippets[it]) }.forEach(::add)
        return selected.values.joinToString("\n---\n").ifBlank { LlmPrompt.trimSource(source.text, limit) }
    }
}
