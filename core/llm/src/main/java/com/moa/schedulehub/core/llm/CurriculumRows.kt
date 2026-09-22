package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 날짜 열이 있는 교육 과정표. 옆 모집표나 비어 있는 주차를 끌어오지 않는다. */
internal object CurriculumRows {
    private val section = Regex("커리큘럼|교육과정|강의계획")
    private val weekly = Regex("매주\\s*([월화수목금토일])(?:요일)?")
    private data class Row(val date: TextLine, val day: LocalDate, val body: TextLine, val phase: TextLine?)

    fun apply(source: RecognizedText, initial: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        val positioned = source.lines.filter { it.width > 0 && it.height > 0 }
        val dates = positioned.mapNotNull { line -> pureDay(line.text, today)?.let { line to it } }
        val output = initial.toMutableList()
        for (header in positioned.filter { section.matches(it.text.replace(Regex("[\\s:：]"), "")) }) {
            val first = dates.filter { (line, _) ->
                line.top >= header.top + header.height && line.top - header.top <= line.height * 6 &&
                    line.left >= header.left - line.height && line.left - header.left - header.width <= line.height * 4
            }.minByOrNull { it.first.top } ?: continue
            val column = dates.filter { (line, _) -> line.top >= first.first.top &&
                abs(line.left - first.first.left) <= maxOf(line.height, first.first.height) }
                .sortedBy { it.first.top }
            val contiguous = column.takeWhile { (line, _) ->
                positioned.none { other -> other !== header && section.matches(other.text.replace(" ", "")) &&
                    other.top in (header.top + header.height)..line.top && abs(other.left - header.left) <= line.height * 2 }
            }.let { rows ->
                val stop = rows.zipWithNext().indexOfFirst { (a, b) -> b.first.top - a.first.top > maxOf(a.first.height, b.first.height) * 4 }
                if (stop < 0) rows else rows.take(stop + 1)
            }
            if (contiguous.map { it.second }.distinct().size < 3) continue
            val rows = contiguous.mapNotNull { (date, day) ->
                val body = positioned.filter { line -> line !== date &&
                    line.left >= date.left + date.width - date.height * .15 &&
                    line.left - date.left - date.width <= date.height * 3 && sameRow(line, date) &&
                    cleanBody(line.text, today).count(Char::isLetter) >= 2 && !ScheduleSemantics.nonEvent(line.text)
                }.minByOrNull { it.left } ?: return@mapNotNull null
                val phase = positioned.filter { line ->
                    line.left >= header.left - date.height && line.left + line.width <= date.left + date.height * .2 &&
                        date.left - line.left - line.width <= date.height * 4 && sameRow(line, date) &&
                        KoreanDateParser.mentionedDates(line.text, today).isEmpty() && ScheduleSemantics.heading(line.text)
                }.maxByOrNull { it.left + it.width }
                Row(date, day, body, phase)
            }
            // 일부 행만 읽히는 표는 기존 후보를 교체하지 않는다.
            if (rows.size != contiguous.size || rows.map { it.day }.distinct().size != rows.size) continue
            // 같은 날 다른 칸에도 일정이 있으면 날짜만으로 어느 후보를 지울지 정할 수 없다.
            if (rows.any { row -> positioned.any { line -> line !== row.date && line !== row.body &&
                KoreanDateParser.mentionedDates(line.text, today) == setOf(row.day) &&
                !(sameRow(line, row.date) && line.left >= row.date.left) }
            }) continue
            val common = commonTime(positioned, rows, today)
            val weekdays = common?.let { weekly.find(it.text)?.groupValues?.get(1)?.singleOrNull() }
            val replacements = rows.map { row ->
                val body = cleanBody(row.body.text, today)
                val title = row.phase?.text?.trim() ?: body
                val role = when {
                    Regex("발표회|시상|수료식").containsMatchIn(title) -> ScheduleRole.EVENT
                    row.phase != null -> ScheduleSemantics.role(row.phase.text)
                    else -> ScheduleRole.EDUCATION
                }
                val ownTime = ActivityExtractor.hasTime(row.body.text)
                val sharedTime = !ownTime && weekdays != null && row.day.dayOfWeek.value == "월화수목금토일".indexOf(weekdays) + 1
                val timeText = if (ownTime) body else if (sharedTime) common!!.text else ""
                val parsed = KoreanDateParser.parse("${row.day} $timeText", today)
                val evidence = listOfNotNull(header, row.phase, row.date, row.body, common?.takeIf { sharedTime })
                val previous = output.firstOrNull { it.startAt?.toLocalDate() == row.day &&
                    (it.endAt == null || it.endAt?.toLocalDate() == row.day) }
                (previous ?: ExtractedEvent()).copy(title = title, role = role,
                    startAt = parsed.start ?: row.day.atStartOfDay(), endAt = parsed.end,
                    timeSpecified = ownTime || sharedTime, source = ExtractedEvent.Source.REGEX,
                    evidenceText = evidence.joinToString("\n") { it.text }, dateInherited = false,
                    needsReview = previous?.needsReview == true || evidence.any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                        PrintedWeekdayGuard.conflicts(row.date.text, today))
            }
            val days = rows.map { it.day }.toSet()
            output.removeAll { it.startAt?.toLocalDate() in days &&
                (it.endAt == null || it.endAt?.toLocalDate() == it.startAt?.toLocalDate()) }
            output += replacements
        }
        return output
    }

    private fun commonTime(lines: List<TextLine>, rows: List<Row>, today: LocalDate): TextLine? {
        val first = rows.minOf { it.day }
        val last = rows.maxOf { it.day }
        val periods = lines.filter { line -> KoreanDateParser.parse(line.text, today).let {
            it.start?.toLocalDate() == first && it.end?.toLocalDate() == last
        } }
        if (periods.size != 1) return null
        val period = periods.single()
        return lines.filter { line -> weekly.containsMatchIn(line.text) && ActivityExtractor.hasTime(line.text) &&
            KoreanDateParser.mentionedDates(line.text, today).isEmpty() && !Regex("문의|상담|접수|업무").containsMatchIn(line.text) &&
            line.top >= period.top + period.height * .7 && line.top - period.top <= period.height * 2 &&
            minOf(line.left + line.width, period.left + period.width) > maxOf(line.left, period.left)
        }.singleOrNull()
    }

    private fun sameRow(a: TextLine, b: TextLine) =
        abs(a.top + a.height / 2.0 - b.top - b.height / 2.0) <= minOf(a.height, b.height) * .65

    private fun pureDay(text: String, today: LocalDate): LocalDate? {
        val parsed = KoreanDateParser.parse(text, today)
        if (parsed.start == null || parsed.end != null || parsed.matchedRanges.size != 1 || ActivityExtractor.hasTime(text)) return null
        val rest = text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）\\[\\]월화수목금토일요일]"), "")
        return parsed.start.toLocalDate().takeIf { rest.isEmpty() }
    }

    private fun cleanBody(text: String, today: LocalDate): String {
        var body = text
        KoreanDateParser.parse(text, today).matchedRanges.sortedByDescending { it.first }.forEach { body = body.removeRange(it) }
        return body.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")
            .replace(Regex("\\s+"), " ").trim(' ', '.', '-', '·', ':', '：')
    }
}
