package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import java.time.LocalDate

/** 같은 이름의 여러 차수를 날짜만 다른 동일 항목처럼 표시하지 않는다. 원문에 있는 차수만 쓴다. */
internal object MilestoneIdentity {
    private val ordinal = Regex("(?<!\\d)\\d{1,2}(?:회차|차(?!원))")

    fun preserveRounds(events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        val groups = events.withIndex().groupBy { it.value.title to it.value.role }
        val labels = mutableMapOf<Int, String>()
        groups.values.filter { group -> group.size > 1 && group.all { it.value.startAt != null } }.forEach { group ->
            val rounds = group.map { indexed ->
                val event = indexed.value
                if (ordinal.containsMatchIn(event.title.orEmpty())) return@forEach
                val evidence = event.evidenceText ?: return@forEach
                val dateStart = KoreanDateParser.parse(evidence,today).matchedRanges.firstOrNull()?.first ?: return@forEach
                val heading=evidence.take(dateStart).trim(' ','-','·','•',':','：')
                val round = ordinal.findAll(heading).map { it.value }.distinct().singleOrNull()
                    ?: return@forEach
                val label=if(heading.startsWith(round) && heading.length<=30 && ScheduleSemantics.heading(heading))
                    heading else "$round ${event.title}"
                Triple(indexed.index,round,label)
            }
            if (rounds.map { it.second }.distinct().size != rounds.size) return@forEach
            rounds.forEach { (index, _, label) -> labels[index] = label }
        }
        return events.mapIndexed { index, event -> labels[index]?.let { event.copy(title=it) } ?: event }
    }
}
