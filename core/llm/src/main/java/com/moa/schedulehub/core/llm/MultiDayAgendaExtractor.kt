package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 날짜 소제목이 반복되는 여러 날의 시간표. 구역별 시각 두 개 이상이 있어야 날짜를 상속한다. */
internal object MultiDayAgendaExtractor {
    private val range=Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val headings=source.lines.filter { line -> line.width>0 && line.height>0 &&
            KoreanDateParser.mentionedDates(line.text,today).size==1 && !ActivityExtractor.hasTime(line.text) &&
            !ScheduleSemantics.nonEvent(line.text) &&
            ScheduleSemantics.role(line.text) in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) }
        if(headings.size<2)return events
        data class Section(val heading:TextLine,val day:LocalDate,val lines:List<TextLine>)
        val sections=headings.mapNotNull { heading ->
            val next=headings.filter { it!==heading && it.top>heading.top &&
                abs(it.left-heading.left)<=maxOf(it.height,heading.height)*2 }
                .minOfOrNull { it.top } ?: Int.MAX_VALUE
            val right=headings.filter { it!==heading && it.left>heading.left+heading.width &&
                abs(it.top-heading.top)<=maxOf(it.height,heading.height)*2 }.minOfOrNull { it.left } ?: Int.MAX_VALUE
            val lines=source.lines.filter { it!==heading && it.top>=heading.top+heading.height*.7 && it.top<next &&
                it.left>=heading.left-heading.height*2 && it.left<right }
            val clocks=lines.filter { range.containsMatchIn(it.text) &&
                KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
            // 날짜만 나열한 안내가 아니라 같은 시각 열이 반복되는 표여야 한다.
            if(clocks.size<2 || clocks.none { a -> clocks.count { b -> abs(a.left-b.left)<=maxOf(a.height,b.height)*2 }>=2 })null
            else Section(heading,KoreanDateParser.mentionedDates(heading.text,today).single(),lines)
        }
        if(sections.map { it.day }.distinct().size<2)return events
        val additions=sections.flatMap { section ->
            val anchor=ExtractedEvent(title=section.heading.text,startAt=section.day.atStartOfDay(),
                role=ScheduleRole.EVENT,timeSpecified=false,source=ExtractedEvent.Source.REGEX,
                evidenceText=section.heading.text,needsReview=section.heading.requiresReview)
            // 한 구역에는 날짜 소제목 하나만 남는다. 다른 날의 시각을 끌어올 수 없다.
            val local=source.copy(lines=listOf(section.heading)+section.lines.filter { line ->
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() })
            TimetableExtractor.supplement(local,listOf(anchor),today).filter { it!==anchor && it.timeSpecified==true }
        }
        if(additions.isEmpty())return events
        val days=additions.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val first=days.minOrNull();val last=days.maxOrNull()
        return events.filterNot { event ->
            val duplicateHeader=sections.any { section -> event.evidenceText.orEmpty().contains(section.heading.text) &&
                additions.any { addition -> addition.startAt==event.startAt && addition.endAt==event.endAt } }
            event.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) && (duplicateHeader ||
                (event.timeSpecified!=true && ((event.startAt?.toLocalDate() in days && event.endAt==null) ||
                    (event.startAt?.toLocalDate()==first && event.endAt?.toLocalDate()==last))))
        }+additions
    }
}
