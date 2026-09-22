package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate

/** 'OT 운영시간'과 '교육 운영시간'을 해당 이름의 일정에만 연결한다. */
internal object NamedScheduleTimes {
    private val clock = Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private fun key(value: String) = value.replace(Regex("(?i)(?<![A-Z0-9])[O0]\\.T\\.?"), "OT")
        .replace(Regex("[\\s※·•:：./]"), "").replace(Regex("^\\d+차"), "")
        .replace(Regex("(?:운영|진행)$"), "")
    fun phase(text: String, today: LocalDate): String {
        var value = text
        KoreanDateParser.parse(text, today).matchedRanges.sortedByDescending { it.first }.forEach { value = value.removeRange(it) }
        return value.replace(Regex("[（(](?:매주|각\\s*주차별)[^）)]*[）)]"), "")
            .replace(Regex("[（(][월화수목금토일]?(?:요일)?[）)]"), "")
            .trim(' ', '.', '/', ':', '：', '~', '〜', '-', '·')
    }
    fun apply(source: RecognizedText, events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        data class Window(val line: TextLine, val key: String, val clock: String)
        val windows = source.lines.mapNotNull { line ->
            if (KoreanDateParser.mentionedDates(line.text, today).isNotEmpty()) return@mapNotNull null
            val range = clock.findAll(line.text).toList().singleOrNull() ?: return@mapNotNull null
            val prefix = line.text.take(range.range.first)
            if (!Regex("(?:운영|진행)?시간\\s*[:：]\\s*$").containsMatchIn(prefix)) return@mapNotNull null
            val label = prefix.replace(Regex("(?:운영|진행)?시간\\s*[:：]\\s*$"), "")
            if (Regex("문의|상담|업무|접수|신청").containsMatchIn(label)) return@mapNotNull null
            val name = key(label)
            if (name.length !in 2..24) null else Window(line, name, range.value)
        }
        return events.map { event ->
            val day = event.startAt?.toLocalDate()
            if (day == null || event.timeSpecified == true || event.role !in setOf(ScheduleRole.EDUCATION, ScheduleRole.EVENT, ScheduleRole.REVIEW)) return@map event
            val anchors = source.lines.filter { line -> event.evidenceText.orEmpty().contains(line.text) &&
                KoreanDateParser.mentionedDates(line.text, today).isNotEmpty() }
            val matched = windows.filter { window -> anchors.any { anchor ->
                anchor.width > 0 && window.line.top >= anchor.top && window.line.top - anchor.top <= anchor.height * 5 &&
                    minOf(anchor.left + anchor.width, window.line.left + window.line.width) > maxOf(anchor.left, window.line.left) &&
                    key(phase(anchor.text, today)) == window.key
            } }
            val choices = matched.map { it.clock.filterNot(Char::isWhitespace) }.distinct().size
            if (choices == 0) return@map event
            if (choices > 1) return@map event.copy(needsReview = true)
            val window = matched.first()
            val time = KoreanDateParser.parse("$day ${window.clock}", today)
            if (time.start == null || time.end == null) event else event.copy(startAt = time.start, endAt = time.end,
                timeSpecified = true, evidenceText = event.evidenceText + "\n" + window.line.text,
                needsReview = event.needsReview || window.line.requiresReview)
        }
    }
}
