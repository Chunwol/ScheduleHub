package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 날짜·시각 아래 따옴표로 주제가 적힌 가로 일별 프로그램 카드. 이미 읽힌 시각만 사용한다. */
internal object QuotedDayAgenda {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val anchors=source.lines.filter { it.width>0 && ActivityExtractor.hasTime(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).size==1 }
        val replacements=mutableMapOf<ExtractedEvent,ExtractedEvent>()
        for(anchor in anchors) {
            val row=anchors.filter { abs(it.top-anchor.top)<=maxOf(it.height,anchor.height) }
            if(row.size<2)continue
            val found=KoreanDateParser.parse(anchor.text,today)
            val next=source.lines.filter { it.top>=anchor.top+anchor.height*.7 && it.top-anchor.top<=anchor.height*2 &&
                abs(it.left-anchor.left)<=anchor.height && it.width<=anchor.width*1.5 &&
                it.text.trim().matches(Regex("^[‘'\"“].{2,80}[’'\"”]$")) }.minByOrNull { it.top } ?: continue
            val event=events.singleOrNull { it.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) &&
                it.startAt==found.start && it.endAt==found.end } ?: continue
            replacements[event]=event.copy(title=next.text.trim().trim('‘','’','\'','"','“','”'),role=ScheduleRole.EVENT,
                evidenceText=event.evidenceText+"\n"+next.text,needsReview=event.needsReview || next.requiresReview)
        }
        if(replacements.size<2)return events
        val days=replacements.values.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        return events.filterNot { e -> e.timeSpecified!=true && e.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) &&
            e.startAt?.toLocalDate()==days.minOrNull() && e.endAt?.toLocalDate()==days.maxOrNull() &&
            days.size>=2 && e.evidenceText.orEmpty().count { it in '가'..'힣' }<=6 }
            .map { replacements[it] ?: it }
    }
}
