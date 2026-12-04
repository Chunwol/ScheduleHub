package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import java.time.LocalTime

/** 모델 응답 검증과 병합이 같은 표제·날짜 항목을 사용한다. 원문은 수정하지 않는다. */
internal class ModelScheduleEvidence(source: RecognizedText, today: LocalDate) {
    private val scoped = CalendarSourceScope.calendar(source)
    private val reference = KoreanDateParser.referenceDate(scoped.text, today)
    private val programRows = ProgramTableRows.read(scoped,reference)
    private val units = ScheduleLayout.lines(scoped, reference).let { lines ->
        lines.flatMapIndexed { index, line ->
            val label = lines.getOrNull(index - 1)?.takeIf {
                key(it).length in 2..12 && KoreanDateParser.mentionedDates(it, reference).isEmpty()
            }
            ActivityExtractor.splitScheduleParts(line, reference).map { it to label }
        }
    }.filterNot { ScheduleSemantics.nonEvent(it.first) }
        .map { (text, label) -> UnitEvidence(text, KoreanDateParser.parseAll(text, reference), label) }

    data class Grounded(val proposed: ExtractedEvent, val event: ExtractedEvent, val genericBanner: Boolean, val structuredRow:Boolean=false)
    private data class UnitEvidence(val text: String, val dates: List<KoreanDateParser.Found>, val label: String? = null) {
        fun roleText(labelled: Boolean) = if (labelled) "$label $text" else text
    }

    fun find(proposed: ExtractedEvent): Grounded? {
        val title = key(proposed.title.orEmpty())
        if (!title.any(Char::isLetter) || title.replace(Regex("[0-9년월일시분초오전후요일]"), "").isBlank() || proposed.startAt == null) return null
        val matches = units.flatMap { unit ->
            val labelled = !key(unit.text).contains(title)
            if (labelled && (unit.label == null || key(unit.label) != title)) return@flatMap emptyList()
            unit.dates.filter { date -> matches(proposed, date, unit.text) && (!labelled || bareDate(unit.text, date)) }
                .map { Triple(unit, it, labelled) }
        }
        val withPlace = proposed.place?.takeIf(String::isNotBlank)?.let { place ->
            matches.filter { (unit, _, _) -> key(unit.text).contains(key(place)) }
        }.orEmpty()
        val matching = withPlace.ifEmpty { matches }
        // 같은 이름이 여러 항목을 가리키는데 기간·역할도 다르면 첫 항목을 임의로 고르지 않는다.
        if (matching.map { (unit, date, labelled) -> Triple(date.start, date.end, ScheduleSemantics.role(unit.roleText(labelled))) }.distinct().size != 1) return null
        if (matching.map { key(it.first.text) }.distinct().size != 1) return null
        val (unit, date, labelled) = matching.first()
        val text = unit.text
        val row=programRows.singleOrNull { it.unitText==text }
        val uncertainReading = scoped.lines.any { line -> line.requiresReview &&
            (key(text).contains(key(line.text)) || key(line.text).contains(key(text))) }
        return Grounded(proposed, proposed.copy(title=row?.title ?: proposed.title,startAt=date.start, endAt=date.end,
            role=ScheduleSemantics.role(unit.roleText(labelled)), timeSpecified=ActivityExtractor.hasTime(text), evidenceText=text,
            needsReview=proposed.needsReview || row?.needsReview==true || uncertainReading || ScheduleSemantics.unresolved(text) || PrintedWeekdayGuard.conflicts(text,reference),
            place=row?.place ?: proposed.place?.takeIf { key(text).contains(key(it)) }), isGenericBanner(text,date),row!=null)
    }

    private fun matches(event: ExtractedEvent, date: KoreanDateParser.Found, text: String): Boolean {
        val end = event.endAt
        if (date.start?.toLocalDate() != event.startAt?.toLocalDate()) return false
        if (end != null && end.toLocalDate() != (date.end ?: date.start)?.toLocalDate()) return false
        return if (ActivityExtractor.hasTime(text)) {
            event.startAt == date.start && (event.endAt == null || event.endAt == date.end)
        } else event.timeSpecified != true && event.startAt?.toLocalTime() in allDayTimes &&
            (end == null || end.toLocalTime() in allDayTimes)
    }

    private fun bareDate(text: String, date: KoreanDateParser.Found): Boolean {
        var rest = text
        date.matchedRanges.sortedByDescending { it.first }.forEach { rest = rest.removeRange(it) }
        return key(rest.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")).none(Char::isLetter)
    }

    private fun isGenericBanner(text: String, date: KoreanDateParser.Found): Boolean {
        var label = text
        date.matchedRanges.sortedByDescending { it.first }.forEach { label = label.removeRange(it) }
        label = label.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")
            .replace(Regex("(?:예정|변경\\s*가능|변동\\s*가능)"), "")
        // '서울 대회기간', '2차 행사'처럼 범위가 붙은 이름은 일반 배너로 줄이지 않는다.
        return key(label) in setOf("행사", "일시", "일자", "대회기간", "행사기간", "행사당일")
    }

    companion object {
        private val allDayTimes = setOf(LocalTime.MIDNIGHT, LocalTime.of(23,59))
        fun key(text: String) = text.filter(Char::isLetterOrDigit)
        fun compatiblePlaces(a: ExtractedEvent, b: ExtractedEvent): Boolean {
            val first=key(a.place.orEmpty())
            val second=key(b.place.orEmpty())
            return first.isBlank() || second.isBlank() || first.contains(second) || second.contains(first)
        }
        fun sameMilestone(existing: ExtractedEvent, proposed: ExtractedEvent): Boolean {
            val evidence=key(existing.evidenceText.orEmpty())
            val sameEvidence=evidence.isNotBlank() && evidence==key(proposed.evidenceText.orEmpty())
            val title=key(existing.title.orEmpty())
            val sameTitle=title.isNotBlank() && title==key(proposed.title.orEmpty())
            // 초안이 문맥에서 역할을 알아낸 경우, 같은 근거의 UNKNOWN을 별도 일정으로 만들지 않는다.
            val compared=if(sameEvidence && proposed.role==ScheduleRole.UNKNOWN)proposed.copy(role=existing.role)else proposed
            return sameWindow(existing,compared) && compatiblePlaces(existing,compared) &&
                (sameEvidence || sameTitle || qualifiedDivisionEcho(existing,compared))
        }
        /** 같은 표 행의 '본선' 재응답으로 이미 구분한 '가족부문 본선'을 지우지 않는다. */
        fun qualifiedDivisionEcho(existing:ExtractedEvent,proposed:ExtractedEvent):Boolean {
            val phase=key(proposed.title.orEmpty()).removeSuffix("일자").removeSuffix("일")
            if(phase !in setOf("본선","결선","경연","행사","일정","일시","날짜") ||
                !key(existing.title.orEmpty()).matches(Regex(".{1,24}부문$phase")))return false
            val evidence=key(proposed.evidenceText.orEmpty())
            return evidence.isNotBlank() && existing.evidenceText.orEmpty().lineSequence().any { key(it)==evidence }
        }
        fun sameWindow(a: ExtractedEvent, b: ExtractedEvent): Boolean {
            if(a.startAt==null || b.startAt==null || a.role!=b.role)return false
            val timedA=a.timeSpecified ?: ActivityExtractor.hasTime(a.evidenceText.orEmpty())
            val timedB=b.timeSpecified ?: ActivityExtractor.hasTime(b.evidenceText.orEmpty())
            if(timedA!=timedB)return false
            // 이전 경로의 하루 종일 일정은 종료가 null, 새 경로는 같은 날23:59일 수 있다.
            return if(timedA)a.startAt==b.startAt && a.endAt==b.endAt
            else a.startAt?.toLocalDate()==b.startAt?.toLocalDate() &&
                (a.endAt ?: a.startAt)?.toLocalDate()==(b.endAt ?: b.startAt)?.toLocalDate()
        }
    }
}
