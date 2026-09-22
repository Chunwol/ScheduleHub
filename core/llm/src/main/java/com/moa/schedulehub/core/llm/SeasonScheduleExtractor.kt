package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 시즌 이름과 같은 행의 기간을 연결한다. 시즌 목록 밖의 심사·발표 일정은 보존한다. */
internal object SeasonScheduleExtractor {
    private val season=Regex("시즌\\s*(\\d{1,2})(?!\\d)")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(!Regex("접수|응모|출품|공모").containsMatchIn(source.text))return events
        val rows=source.lines.mapNotNull { header ->
            val number=season.find(header.text)?.groupValues?.get(1) ?: return@mapNotNull null
            if(header.text.length>20)return@mapNotNull null
            val row=source.lines.filter { it!==header && it.left>=header.left+header.width-header.height*.3 &&
                it.left-header.left-header.width<=header.height*6 &&
                abs(it.top+it.height/2-header.top-header.height/2)<=minOf(header.height,it.height)*.8 &&
                KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }.minByOrNull { it.left }
                ?: return@mapNotNull null
            Triple(number,header,row)
        }.distinctBy { it.first }
        if(rows.size<2)return events
        val replacements=rows.mapNotNull { (number,header,row) ->
            var value=row.text
            var repaired=false
            // 분리점이 빠진 '812-8.31'은 다른 줄에 완전히 적힌 8.12와 일치할 때만 복원한다.
            // 별도 근거가 없거나 후보가 두 개면 그대로 두어 사용자가 확인하게 한다.
            if(KoreanDateParser.mentionedDates(value,today).size==1) {
                val damaged=Regex("(?<!\\d)(\\d{3,4})(?=\\s*[-~]\\s*\\d{1,2}[./])").find(value)
                if(damaged!=null) {
                    val candidates=source.lines.filter { it!==row }.flatMap { KoreanDateParser.mentionedDates(it.text,today) }
                        .distinct().filter { "${it.monthValue}${it.dayOfMonth}"==damaged.value }
                    if(candidates.size==1) {
                        val date=candidates.single()
                        value=value.replaceRange(damaged.range,"${date.monthValue}.${date.dayOfMonth}")
                        repaired=true
                    }
                }
            }
            val parsed=KoreanDateParser.parse(value,today)
            if(parsed.start==null || parsed.end==null)return@mapNotNull null
            val original=events.firstOrNull { it.evidenceText.orEmpty().contains(row.text) }
            val event=(original ?: ExtractedEvent()).copy(title="시즌${number}",startAt=parsed.start,endAt=parsed.end,
                role=ScheduleRole.APPLICATION,source=ExtractedEvent.Source.REGEX,timeSpecified=ActivityExtractor.hasTime(value),
                evidenceText="${header.text} ${row.text}",needsReview=repaired || header.requiresReview || row.requiresReview || ScheduleSemantics.unresolved(row.text))
            row to event
        }
        if(replacements.size<2)return events
        val first=replacements.minOf { it.second.startAt!! }
        val last=replacements.maxOf { it.second.endAt!! }
        return events.filterNot { old ->
            replacements.any { (row,_) -> old.evidenceText.orEmpty().contains(row.text) } ||
                (old.role==ScheduleRole.UNKNOWN && old.timeSpecified!=true && old.startAt==first && old.endAt==last)
        }+replacements.map { it.second }
    }
}
