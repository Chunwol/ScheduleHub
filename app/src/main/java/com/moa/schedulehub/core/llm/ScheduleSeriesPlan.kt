package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 회차 목록을 먼저 묶어 두고, 반복 생성과 최종 후보 정리가 같은 근거를 사용하게 한다. */
internal data class ScheduleSeriesPlan(
    val rows: List<Row>,
    val period: TextLine,
    val periodHeading: TextLine,
    val clock: TextLine,
    val clockText: String,
    val weekdays: Set<Int>,
) {
    data class Row(val number: Int, val marker: TextLine, val date: TextLine,
                   val title: TextLine, val day: LocalDate, val ownedLines: List<TextLine>)

    fun ownsPeriod(line: TextLine) = line == period

    fun resolve(events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        val first = rows.minOf { it.day }
        val last = rows.maxOf { it.day }
        val parents = events.filter { it.startAt?.toLocalDate() == first && it.endAt?.toLocalDate() == last &&
            it.role in setOf(ScheduleRole.EDUCATION, ScheduleRole.EVENT, ScheduleRole.UNKNOWN) &&
            it.evidenceText.orEmpty().contains(period.text) }
        // 근거가 같은 후보만 합친다. 접수 등 날짜가 같은 다른 역할은 남긴다.
        fun owner(event: ExtractedEvent): Row? = rows.singleOrNull { row ->
            event.role in setOf(ScheduleRole.EDUCATION, ScheduleRole.EVENT, ScheduleRole.UNKNOWN) &&
                event.startAt?.toLocalDate() == row.day &&
                (event.endAt == null || event.endAt?.toLocalDate() == row.day) &&
                row.ownedLines.any { line -> line.text.length >= 3 && event.evidenceText.orEmpty().contains(line.text) }
        }
        val claimed = events.mapNotNull { event -> owner(event)?.let { it to event } }.groupBy({ it.first }, { it.second })
        val emitted = rows.map { row ->
            val previous = claimed[row].orEmpty()
            val useTime = weekdays.isEmpty() || row.day.dayOfWeek.value in weekdays
            val time = KoreanDateParser.parse("${row.day} ${if (useTime) clockText else ""}", today)
            val evidence = (listOf(row.marker, row.title, row.date, period, periodHeading) +
                listOfNotNull(clock.takeIf { useTime })).distinct()
            (previous.firstOrNull() ?: parents.firstOrNull() ?: ExtractedEvent()).copy(
                title = row.title.text.trim(), role = ScheduleRole.EDUCATION,
                startAt = time.start ?: row.day.atStartOfDay(), endAt = time.end,
                timeSpecified = useTime, source = ExtractedEvent.Source.REGEX, dateInherited = false,
                evidenceText = evidence.joinToString("\n") { it.text },
                needsReview = previous.any { it.needsReview } || evidence.any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                    PrintedWeekdayGuard.conflicts(row.date.text, today))
        }
        val remaining = events.filterNot { it in parents || owner(it) != null }
        // 전체 기간은 회차 하나의 시각으로 시작/종료하지 않는다.
        val parent = parents.firstOrNull()?.copy(title = periodHeading.text.trim(), role = ScheduleRole.EVENT,
            startAt = first.atStartOfDay(), endAt = last.atTime(23, 59), timeSpecified = false,
            evidenceText = "${periodHeading.text}\n${period.text}",
            needsReview = parents.any { it.needsReview } || period.requiresReview || periodHeading.requiresReview)
        return remaining + listOfNotNull(parent) + emitted
    }

    companion object {
        private val ordinal = Regex("^(\\d{1,2})회차$")
        private val clockRange = Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
        private val weekly = Regex("매주\\s*([월화수목금토일](?:\\s*[,·/]\\s*[월화수목금토일])*)\\s*(?:요일)?")

        fun build(source: RecognizedText, today: LocalDate): List<ScheduleSeriesPlan> {
            if (!Regex("교육|교실|강좌|수업|강의").containsMatchIn(source.text)) return emptyList()
            val lines = source.lines.filter { it.width > 0 && it.height > 0 }
            val markers = lines.mapNotNull { line -> ordinal.matchEntire(line.text.trim())?.groupValues?.get(1)?.toIntOrNull()?.let { line to it } }
            val dates = lines.mapNotNull { line -> pureDay(line.text, today)?.let { line to it } }
            val result = mutableListOf<ScheduleSeriesPlan>()
            for ((start, _) in markers.filter { it.second == 1 }) {
                // 한 열의 1..N 순서를 모두 읽어야 목록으로 인정한다. 끊어진 회차는 추측하지 않는다.
                val column = markers.filter { (line, _) -> line.top >= start.top && abs(line.left - start.left) <= start.height }
                    .sortedBy { it.first.top }.takeWhile { it.first === start || it.second != 1 }
                if (column.size < 3 || column.map { it.second } != (1..column.size).toList()) continue
                val rows = column.mapNotNull { (marker, number) ->
                    val date = dates.filter { (line, _) ->
                        line.top >= marker.top + marker.height * .7 && line.top - marker.top <= marker.height * 2 &&
                            abs(line.left - marker.left) <= marker.height * .5
                    }.singleOrNull() ?: return@mapNotNull null
                    // 표제는 회차와 같은 높이에 놓인 첫 글줄이다. 다음 줄 질문/설명을 제목으로 올리지 않는다.
                    val title = lines.filter { line -> line.left >= marker.left + marker.width &&
                        line.left - marker.left - marker.width <= marker.height * 3 &&
                        abs(center(line) - center(marker)) <= minOf(line.height, marker.height) * .6 &&
                        line.height >= marker.height * .55 && line.text.count(Char::isLetter) >= 2 &&
                        KoreanDateParser.mentionedDates(line.text, today).isEmpty() && !ActivityExtractor.hasTime(line.text)
                    }.minByOrNull { it.left } ?: return@mapNotNull null
                    val owned = lines.filter { line -> line.top >= marker.top - marker.height * .2 &&
                        line.top <= date.first.top + date.first.height * 2 &&
                        line.left >= marker.left - marker.height * .3 &&
                        line.left <= title.left + title.width }
                    Row(number, marker, date.first, title, date.second, owned)
                }
                if (rows.size != column.size || rows.map { it.day }.distinct().size != rows.size) continue
                // 같은 날짜가 다른 칸에도 적혔다면 문자열만으로 후보 소유권을 확정하지 않는다.
                if (rows.any { row -> lines.any { line -> line !in row.ownedLines &&
                        KoreanDateParser.mentionedDates(line.text, today) == setOf(row.day) }
                    }) continue
                val first = rows.minOf { it.day }
                val last = rows.maxOf { it.day }
                val periods = lines.filter { line -> KoreanDateParser.parse(line.text, today).let {
                    it.start?.toLocalDate() == first && it.end?.toLocalDate() == last
                } }
                if (periods.size != 1) continue
                val period = periods.single()
                val heading = lines.filter { line ->
                    line.text.replace(" ", "") in setOf("진행기간", "교육기간", "강의기간", "활동기간", "프로그램기간") &&
                        ((line.top + line.height <= period.top + period.height * .3 &&
                            period.top - line.top - line.height <= period.height * 2 && overlap(line, period)) ||
                            (line.left + line.width <= period.left && period.left - line.left - line.width <= period.height * 4 &&
                                abs(center(line) - center(period)) <= maxOf(line.height, period.height)))
                }.singleOrNull() ?: continue
                val clocks = (listOf(period) + lines.filter { line ->
                    line.top >= period.top + period.height * .7 && line.top - period.top <= period.height * 2 &&
                        overlap(line, period) && KoreanDateParser.mentionedDates(line.text, today).isEmpty()
                }).filter { clockRange.containsMatchIn(it.text) && !Regex("문의|상담|업무|접수").containsMatchIn(it.text) }
                if (clocks.size != 1) continue
                val clock = clocks.single()
                val count = Regex("(?<!\\d)(\\d{1,2})\\s*회(?:차)?").findAll(period.text + " " + clock.text)
                    .mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()
                if (count.size > 1 || (count.size == 1 && count.single() != rows.size)) continue
                val weekdays = weekly.find(period.text + " " + clock.text)?.groupValues?.get(1).orEmpty()
                    .filter { it in "월화수목금토일" }.map { "월화수목금토일".indexOf(it) + 1 }.toSet()
                result += ScheduleSeriesPlan(rows, period, heading, clock, clockRange.find(clock.text)!!.value, weekdays)
            }
            // 겹치는 계획은 임의로 하나를 고르지 않는다.
            return result.filter { plan -> result.none { other -> other !== plan &&
                (other.period == plan.period || other.rows.any { row -> plan.rows.any { it.date == row.date } }) } }
        }

        private fun pureDay(text: String, today: LocalDate): LocalDate? {
            val parsed = KoreanDateParser.parse(text, today)
            if (parsed.start == null || parsed.end != null || parsed.matchedRanges.size != 1 || ActivityExtractor.hasTime(text)) return null
            val rest = text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）\\[\\]월화수목금토일요일]"), "")
            return parsed.start.toLocalDate().takeIf { rest.isEmpty() }
        }
        private fun center(line: TextLine) = line.top + line.height / 2.0
        private fun overlap(a: TextLine, b: TextLine) =
            minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left) >= minOf(a.width, b.width) * .5
    }
}
