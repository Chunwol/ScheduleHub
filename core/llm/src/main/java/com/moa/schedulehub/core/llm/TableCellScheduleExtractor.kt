package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 프로그램명/일정 열이 명시된 선 있는 표만 보완한다. 일반 포스터의 가까운 문단을 끌어오지 않는다. */
internal object TableCellScheduleExtractor {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(source.tableCells.isEmpty())return events
        fun lines(cell:TextCell)=source.lines.filter(cell::contains).sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
        fun text(cell:TextCell)=lines(cell).joinToString("") { it.text }.replace(Regex("\\s+"),"")
        val names=source.tableCells.filter { text(it) in setOf("프로그램","프로그램명","교육명","과정명","행사명") }
        val dates=source.tableCells.filter { text(it) in setOf("운영일정","일정","일시","날짜","교육일정") }
        val replacements=mutableMapOf<ExtractedEvent,ExtractedEvent>()
        for(nameHeader in names) for(dateHeader in dates) {
            if(abs(nameHeader.top-dateHeader.top)>maxOf(nameHeader.height,dateHeader.height)*.2)continue
            val dateCells=source.tableCells.filter { it.top>=dateHeader.top+dateHeader.height && aligned(it,dateHeader) }
            for(dateCell in dateCells) {
                // 닫힌 셀의 세로 범위가 같은 행일 때만 옆 프로그램명을 사용한다.
                val nameCell=source.tableCells.singleOrNull { it.top>=nameHeader.top+nameHeader.height && aligned(it,nameHeader) &&
                    abs(it.top-dateCell.top)<=4 && abs(it.top+it.height-dateCell.top-dateCell.height)<=4 } ?: continue
                val name=lines(nameCell).joinToString(" ") { it.text }.trim()
                if(name.length !in 2..80 || KoreanDateParser.mentionedDates(name,today).isNotEmpty())continue
                val role=ScheduleSemantics.role(name)
                if(role==ScheduleRole.UNKNOWN)continue
                val originalLines=lines(dateCell)
                val consumed=mutableSetOf<TextLine>()
                val dateLines=originalLines.mapNotNull { line ->
                    if(line in consumed)return@mapNotNull null
                    val link=source.dateRangeLinks.firstOrNull { it.startLeft==line.left && it.startTop==line.top }
                    val end=link?.let { l -> originalLines.firstOrNull { it.left==l.endLeft && it.top==l.endTop } }
                    if(end==null)line else { consumed+=end;line.copy(text=line.text+" ~ "+end.text) }
                }
                for((index,line) in dateLines.withIndex()) {
                    val found=KoreanDateParser.parseAll(line.text,today).filter { it.start!=null }
                    if(found.isEmpty())continue
                    val modality=dateLines.take(index).lastOrNull()?.text?.trim()
                        ?.takeIf { it in setOf("온라인","오프라인","온·오프라인","온오프라인") }.orEmpty()
                    val title=listOf(modality,name).filter(String::isNotBlank).joinToString(" ")
                    for(date in found) for(event in events) {
                        if(event.startAt!=date.start || event.endAt!=date.end)continue
                        if(!event.evidenceText.orEmpty().replace(" ","").contains(line.text.replace(" ","")))continue
                        replacements[event]=event.copy(title=title,role=role,evidenceText="$title\n${line.text}")
                    }
                }
            }
        }
        return events.map { replacements[it] ?: it }
    }
    private fun aligned(a:TextCell,b:TextCell):Boolean =
        minOf(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)>=minOf(a.width,b.width)*.85
}
