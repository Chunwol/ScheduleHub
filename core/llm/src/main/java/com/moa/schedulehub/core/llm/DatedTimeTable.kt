package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 일정/시간 열과 닫힌 날짜 셀이 확인된 교육표. 한 날짜의 오후·저녁 선택지는 따로 보존한다. */
internal object DatedTimeTable {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val lines=source.lines
        val dateHeader=lines.filter { it.text.trim() in setOf("일정","날짜","교육일정") }
        for(header in dateHeader) {
            val timeHeader=lines.singleOrNull { it.text.trim()=="시간" && it.left>header.left &&
                abs(it.top-header.top)<=maxOf(it.height,header.height) } ?: continue
            val kindHeader=lines.singleOrNull { it.text.trim()=="구분" && it.left<header.left &&
                abs(it.top-header.top)<=maxOf(it.height,header.height) } ?: continue
            val rows=source.tableCells.mapNotNull { cell ->
                if(cell.top<=header.top || header.left+header.width/2 !in cell.left until cell.left+cell.width)return@mapNotNull null
                val dates=lines.filter(cell::contains).filter { KoreanDateParser.mentionedDates(it.text,today).size==1 }
                if(dates.size==1)cell to dates.single() else null
            }.distinctBy { it.first.top }
            if(rows.size<2)continue
            val typeLines=lines.filter { it.top>=rows.minOf { row -> row.first.top } &&
                it.top<rows.maxOf { row -> row.first.top+row.first.height } &&
                abs(it.left+it.width/2.0-kindHeader.left-kindHeader.width/2.0)<=kindHeader.height &&
                it.text.trim().matches(Regex("OT|교육|오리엔테이션",RegexOption.IGNORE_CASE)) }
            if(typeLines.isEmpty())continue
            val added=rows.flatMap { (cell,anchor) ->
                val day=KoreanDateParser.mentionedDates(anchor.text,today).single()
                val kind=typeLines.firstOrNull { it.top+it.height/2 in cell.top until cell.top+cell.height }?.text
                    ?: typeLines.singleOrNull { it.text.trim()=="교육" }?.text ?: return@flatMap emptyList()
                val clocks=lines.filter { line -> line.top+line.height/2 in cell.top until cell.top+cell.height &&
                    abs(line.left+line.width/2.0-timeHeader.left-timeHeader.width/2.0)<=timeHeader.height*1.5 &&
                    KoreanDateParser.mentionedDates(line.text,today).isEmpty() &&
                    Regex("^[\\s0-9:시분오전후~〜–—-]+$").matches(line.text) }
                val chooseTime=clocks.size>1 && lines.any { line ->
                    line.top+line.height/2 in cell.top until cell.top+cell.height && line.left>timeHeader.left &&
                        Regex("(?:1|한)\\s*개\\s*선택|오후.*저녁.*중").containsMatchIn(line.text) }
                clocks.mapNotNull { clock ->
                    val found=KoreanDateParser.parse("$day ${clock.text}",today)
                    if(found.start==null || found.end==null || !ActivityExtractor.hasTime(clock.text))return@mapNotNull null
                    ExtractedEvent(title=kind.trim(),startAt=found.start,endAt=found.end,role=ScheduleRole.EDUCATION,
                        timeSpecified=true,source=ExtractedEvent.Source.REGEX,dateInherited=true,
                        evidenceText=kind+"\n"+anchor.text+"\n"+clock.text,
                        needsReview=chooseTime || anchor.requiresReview || clock.requiresReview)
                }
            }
            if(added.size<2)continue
            val days=added.mapNotNull { it.startAt?.toLocalDate() }.toSet()
            return events.filterNot { it.startAt?.toLocalDate() in days &&
                it.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN,ScheduleRole.EDUCATION) }+added
        }
        return events
    }
}
