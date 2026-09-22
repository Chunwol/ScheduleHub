package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 구분·일정·장소·활동내용처럼 열 이름이 있는 표. 읽은 날짜 행 안에서만 내용을 묶는다. */
internal object ProgramTableRows {
    private val nameHeaders=setOf("활동내용","교육내용","프로그램명","행사명")
    private val dateHeaders=setOf("일정","일시","날짜","교육일정","활동일정")
    private val otherHeaders=setOf("구분","장소","비고")
    private val stops=setOf("문의","문의사항","지원방법","참가방법","활동혜택","참가대상","신청방법")
    private fun key(text:String)=text.filterNot(Char::isWhitespace)
    private fun center(line:TextLine)=line.top+line.height/2.0
    private fun centerX(line:TextLine)=line.left+line.width/2.0
    data class Row(val date:TextLine,val parsed:KoreanDateParser.Found,val title:String,val role:ScheduleRole,
        val place:String?,val evidence:String,val needsReview:Boolean) {
        val unitText get()="$title ${date.text}"
    }

    fun read(source:RecognizedText,today:LocalDate):List<Row> {
        val lines=source.lines.filter { it.width>0 && it.height>0 }
        val output=mutableListOf<Row>()
        for(name in lines.filter { key(it.text) in nameHeaders }) {
            val headers=lines.filter { abs(center(it)-center(name))<=maxOf(it.height,name.height)*.55 &&
                key(it.text) in nameHeaders+dateHeaders+otherHeaders }.sortedBy(::centerX)
            val dateHeader=headers.singleOrNull { key(it.text) in dateHeaders } ?: continue
            if(headers.size<3 || headers.none { key(it.text) in otherHeaders } ||
                headers.zipWithNext().any { (a,b) -> a.left+a.width>b.left })continue
            val tableBottom=lines.filter { it.top>name.top+name.height && key(it.text) in stops &&
                it.left<=headers.first().left+name.height*2 }.minOfOrNull { it.top } ?: Int.MAX_VALUE
            fun column(header:TextLine,line:TextLine):Boolean {
                val index=headers.indexOf(header)
                val x=centerX(header)
                val left=headers.getOrNull(index-1)?.let { (centerX(it)+x)/2 }
                    ?: (header.left-name.height*2.0)
                val right=headers.getOrNull(index+1)?.let { (centerX(it)+x)/2 }
                    ?: (header.left+header.width+name.height*2.0)
                return centerX(line)>left && centerX(line)<right
            }
            val dates=lines.mapNotNull { line ->
                if(line.top<=dateHeader.top+dateHeader.height || line.top>=tableBottom ||
                    line.top-dateHeader.top>dateHeader.height*30 || !column(dateHeader,line))return@mapNotNull null
                pureDate(line.text,today)?.let { line to it }
            }.sortedBy { center(it.first) }.let { candidates ->
                if(candidates.isEmpty() || candidates.first().first.top-dateHeader.top-dateHeader.height>dateHeader.height*3)emptyList()
                else {
                    val gap=candidates.zipWithNext().indexOfFirst { (a,b) ->
                        b.first.top-a.first.top>maxOf(a.first.height,b.first.height)*6 }
                    if(gap<0)candidates else candidates.take(gap+1)
                }
            }
            if(dates.size<3)continue
            val notice=lines.filter { note -> note.top+note.height<=name.top &&
                name.top-note.top-note.height<=name.height*2 &&
                centerX(note) in (headers.first().left.toDouble())..(headers.last().left+headers.last().width.toDouble()) &&
                Regex("^(?:아래|다음)(?:의)?일정.*(?:변동|변경).*(?:있음|있습니다|가능)")
                    .containsMatchIn(key(note.text).trimStart('※','*','·')) &&
                KoreanDateParser.mentionedDates(note.text,today).isEmpty()
            }.singleOrNull()
            for((index,pair) in dates.withIndex()) {
                val (date,parsed)=pair
                // 같은 문자열의 날짜가 다른 곳에도 있으면 모델 근거를 문자열만으로 특정하지 않는다.
                if(lines.count { key(it.text)==key(date.text) }!=1)continue
                val previous=dates.getOrNull(index-1)?.first
                val next=dates.getOrNull(index+1)?.first
                val top=previous?.let { (center(it)+center(date))/2 } ?: maxOf(name.top+name.height.toDouble(),center(date)-date.height*1.5)
                val bottom=next?.let { (center(it)+center(date))/2 } ?: minOf(tableBottom.toDouble(),center(date)+date.height*1.5)
                fun cell(header:TextLine)=lines.filter { it !in headers && center(it)>top && center(it)<bottom &&
                    column(header,it) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }.sortedBy { it.top }
                val bodies=cell(name)
                if(bodies.isEmpty() || bodies.size>4 || bodies.any { ScheduleSemantics.nonEvent(it.text) })continue
                val pieces=bodies.map { it.text.trim().trim('<','>','(',')','（','）','〈','〉','《','》') }
                // 기관명 한 줄보다 같은 칸에 명시된 교육 이름을 사용한다. 괄호 안 행사명은 빼지 않는다.
                val firstAction=pieces.indexOfFirst { ScheduleSemantics.role(it)!=ScheduleRole.UNKNOWN }
                val named=if(firstAction>0 && pieces.drop(firstAction).any { ScheduleSemantics.role(it)==ScheduleRole.EDUCATION } &&
                    bodies.take(firstAction).none { Regex("^[<（(〈《]").containsMatchIn(it.text.trim()) })pieces.drop(firstAction) else pieces
                val title=named.joinToString(" ").trim()
                val role=ScheduleSemantics.role(title)
                if(title.length !in 2..100 || role==ScheduleRole.UNKNOWN)continue
                val phase=headers.singleOrNull { key(it.text)=="구분" }?.let(::cell).orEmpty()
                val phaseRole=phase.singleOrNull()?.text?.let { if(key(it)=="현장")ScheduleRole.EVENT else ScheduleSemantics.role(it) }
                val conflict=phaseRole!=null && phaseRole!=ScheduleRole.UNKNOWN && phaseRole!=role
                val placeLines=headers.singleOrNull { key(it.text)=="장소" }?.let(::cell).orEmpty()
                val place=placeLines.joinToString(" ") { it.text }.takeIf { it.length in 2..100 }
                val evidence=(listOf("$title ${date.text}")+phase.map { "구분: ${it.text}" }+
                    bodies.map { "활동내용: ${it.text}" }+placeLines.map { "장소: ${it.text}" }+listOfNotNull(notice?.text)).joinToString("\n")
                output+=Row(date,parsed,title,role,place,evidence,conflict || notice!=null ||
                    (headers+listOf(date)+phase+bodies+placeLines).any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                    PrintedWeekdayGuard.conflicts(date.text,today))
            }
        }
        // 서로 다른 표 해석이 겹치면 원래 경로에 맡긴다.
        return output.groupBy { it.date }.values.mapNotNull { group -> group.distinct().singleOrNull() }
    }

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val rows=read(source,today)
        return events.map { event ->
            val row=rows.singleOrNull { it.parsed.start==event.startAt && it.parsed.end==event.endAt &&
                event.evidenceText.orEmpty().contains(it.date.text) } ?: return@map event
            event.copy(title=row.title,role=row.role,place=row.place ?: event.place,
                evidenceText=row.evidence,needsReview=event.needsReview || row.needsReview)
        }
    }

    private fun pureDate(text:String,today:LocalDate):KoreanDateParser.Found? {
        val dates=KoreanDateParser.parseAll(text,today)
        val parsed=dates.singleOrNull()?.takeIf { it.start!=null } ?: return null
        var rest=text
        parsed.matchedRanges.sortedByDescending { it.first }.forEach { rest=rest.removeRange(it) }
        rest=rest.replace(Regex("[（(\\[][월화수목금토일](?:요일)?[）)\\]]"),"")
            .replace(Regex("오전|오후|아침|저녁|시|분|일|까지"),"")
            .replace(Regex("[0-9\\s.,:/~〜–—()-]"),"")
        return parsed.takeIf { rest.isEmpty() }
    }
}
