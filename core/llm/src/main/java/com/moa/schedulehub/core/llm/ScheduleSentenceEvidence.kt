package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** 날짜 뒤에서 줄바꿈된 문장만 이어 읽는다. 저장 원문과 날짜 값은 바꾸지 않는다. */
internal object ScheduleSentenceEvidence {
    private val unfinished = Regex("(?:은|는|을|를|에|에게|에서|로|으로|의|와|과|및|통해|하여)$")
    private val boundary = Regex("^[\\s]*[※*•●■□▶▷]|^[가-힣A-Za-z0-9][.)]\\s|^[^:：]{1,12}[:：]")
    private val dateLike = Regex("\\d{1,4}\\s*[./년월-]\\s*\\d")

    fun expand(text: String, source: RecognizedText, today: LocalDate): String {
        if (ScheduleSemantics.role(text) != ScheduleRole.UNKNOWN ||
            KoreanDateParser.mentionedDates(text, today).isEmpty() ||
            !unfinished.containsMatchIn(text.trim())) return text
        val matches = source.lines.withIndex().filter { (_, line) ->
            line.text.length >= 8 && text.contains(line.text) &&
                KoreanDateParser.mentionedDates(line.text, today).isNotEmpty()
        }
        val anchor = matches.singleOrNull() ?: return text
        var current = anchor
        val collected = mutableListOf<String>()
        repeat(3) {
            val next = nextLine(source, current.index, current.value) ?: return textWith(text, collected)
            val line = next.value
            // 다음 날짜, 새로운 항목, 별도 시각은 이 문장의 의미 근거로 가져오지 않는다.
            if (boundary.containsMatchIn(line.text) || ScheduleSemantics.heading(line.text) ||
                dateLike.containsMatchIn(line.text) || KoreanDateParser.mentionedDates(line.text, today).isNotEmpty() || ActivityExtractor.hasTime(line.text) ||
                line.requiresReview || line.text.length > 180) return textWith(text, collected)
            collected += line.text
            current = next
            if (!unfinished.containsMatchIn(line.text.trim())) return textWith(text, collected)
        }
        return textWith(text, collected)
    }

    private fun textWith(text: String, continuation: List<String>) =
        (listOf(text) + continuation).joinToString("\n")

    private fun nextLine(source: RecognizedText, index: Int, anchor: TextLine): IndexedValue<TextLine>? {
        if (anchor.width <= 0 || anchor.height <= 0) {
            if (source.lines.any { it.width > 0 }) return null
            return source.lines.getOrNull(index + 1)?.let { IndexedValue(index + 1, it) }
        }
        val below = source.lines.withIndex().filter { (_, line) ->
            line.width > 0 && line.height > 0 && line.top > anchor.top + anchor.height * .65 &&
                line.top - anchor.top - anchor.height <= anchor.height * 1.1 &&
                abs(line.left - anchor.left) <= anchor.height * 1.5 &&
                minOf(line.left + line.width, anchor.left + anchor.width) - maxOf(line.left, anchor.left) >=
                    minOf(line.width, anchor.width) * .8
        }.sortedBy { it.value.top }
        val first = below.firstOrNull() ?: return null
        if (first.value.height.toDouble() !in (anchor.height * .65)..(anchor.height * 1.4) ||
            below.drop(1).any { abs(it.value.top - first.value.top) < first.value.height * .5 }) return null
        return first
    }
}
