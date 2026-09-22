package com.moa.schedulehub.core.llm

import java.time.LocalDate

/** 날짜의 슬래시와 일정 항목 사이의 슬래시를 구분한다. 원문 구간만 잘라서 돌려준다. */
internal object ScheduleClauseSplitter {
    private val separator = Regex("[/／]")
    private val afterDate = Regex("[\\s.()（）\\[\\]월화수목금토일요일]*")
    private val url = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

    fun split(text: String, today: LocalDate): List<String> {
        val dates = KoreanDateParser.datesWithRanges(text, today)
        if (dates.size < 2) return listOf(text)
        val urls = url.findAll(text).map { it.range }.toList()
        val cuts = mutableListOf<Int>()
        var start = 0
        separator.findAll(text).forEach { mark ->
            val at = mark.range.first
            if (dates.any { at in it.second } || urls.any { at in it }) return@forEach
            val previous = dates.lastOrNull { it.second.last < at && it.second.first >= start } ?: return@forEach
            val following = dates.firstOrNull { it.second.first > at } ?: return@forEach
            // 문장의 중간, 날짜 나열, 제목 내부의 '/'에는 새 항목이라는 근거가 없다.
            if (!afterDate.matches(text.substring(previous.second.last + 1, at))) return@forEach
            val label = text.substring(at + 1, following.second.first).trim(' ', '(', '（', '[', ':', '：')
            if (!ScheduleSemantics.heading(label)) return@forEach
            val left = text.substring(start, at)
            if (ScheduleSemantics.role(left) == com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN) return@forEach
            cuts += at
            start = at + 1
        }
        if (cuts.isEmpty()) return listOf(text)
        return (cuts + text.length).mapIndexed { i, end ->
            text.substring(if (i == 0) 0 else cuts[i - 1] + 1, end).trim()
        }
    }
}
