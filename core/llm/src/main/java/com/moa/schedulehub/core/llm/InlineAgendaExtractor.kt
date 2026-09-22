package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** '날짜 시각 학과 장소'가 반복되는 설명회 표의 한 행을 나눈다. 자유 문장에는 적용하지 않는다. */
internal object InlineAgendaExtractor {
    private val clock=Regex("(?<!\\d)(?:오전|오후)?\\s*\\d{1,2}(?:\\s*시[|ㅣ]?(?:\\s*\\d{1,2}\\s*분)?|:[0-5]\\d)")
    private val venue=Regex("(?:[A-Za-z0-9가-힣]+(?:회관|교육센터|금융타워|연구동|실험동)|[A-Z]\\d+\\s*\\d+호).*$")
    private val action=Regex("랩투어|오픈랩|교수면담|연구실면담|설명회")

    fun apply(source:RecognizedText,initial:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(!source.text.contains("설명회") || source.lines.none { it.width>0 })return initial
        val anchors=source.lines.filter { line ->
            KoreanDateParser.mentionedDates(line.text,today).size==1 && clock.containsMatchIn(line.text) &&
                line.text.trim().firstOrNull()?.isDigit()==true &&
                ScheduleSemantics.role(line.text) !in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION,ScheduleRole.REVIEW) }
        if(anchors.size<3)return initial
        val additions=mutableListOf<ExtractedEvent>()
        val replaced=mutableSetOf<ExtractedEvent>()
        for(anchor in anchors) {
            val parsed=KoreanDateParser.parse(anchor.text,today)
            val date=parsed.start?.toLocalDate() ?: continue
            val lastDateEnd=parsed.matchedRanges.maxOfOrNull { it.last } ?: continue
            val own=slots(anchor.text.substring(lastDateEnd+1),anchor,source,date,today)
            if(own.isEmpty())continue
            additions+=own
            // 본문 행이 이전 경로에서 장소명 속 '교육'로 분류되어도 원문 시각이 같으면 교체한다.
            initial.filter { e -> e.startAt?.toLocalDate()==date && e.evidenceText?.contains(anchor.text)==true }
                .forEach { replaced+=it }
            val nextDate=anchors.filter { it!==anchor && abs(it.left-anchor.left)<anchor.height*2 && it.top>anchor.top }
                .minOfOrNull { it.top } ?: Int.MAX_VALUE
            val continuation=source.lines.filter { line -> line.top>anchor.top && line.top<minOf(nextDate,anchor.top+anchor.height*2) &&
                line.left>anchor.left && line.left<anchor.left+anchor.width &&
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() && clock.find(line.text)?.range?.first==0 }
            for(line in continuation)additions+=slots(line.text,line,source,date,today)
        }
        return initial.filterNot { it in replaced }+additions
    }

    private fun slots(text:String,line:TextLine,source:RecognizedText,date:LocalDate,today:LocalDate):List<ExtractedEvent> {
        val matches=clock.findAll(text).toList()
        if(matches.zipWithNext().any { (a,b) -> text.substring(a.range.last+1,b.range.first).trim().matches(Regex("[~〜–—-]+")) })return emptyList()
        return matches.mapIndexedNotNull { index,match ->
            val tail=text.substring(match.range.last+1,matches.getOrNull(index+1)?.range?.first ?: text.length)
                .trim(' ','/','|','·')
            // 두 시각이 ~로 이어졌다면 두 일정이 아니라 시간 범위다.
            if(tail.isEmpty() || tail.matches(Regex("[~〜–—-]+")))return@mapIndexedNotNull null
            var title=tail.substringBefore('*').trim()
            if(title.contains("오픈램") && line.alternatives.any { it.contains("오픈랩") })title=title.replace("오픈램","오픈랩")
            val namedAction=action.find(title)
            val trailingStart=namedAction?.range?.last?.plus(1) ?: 0
            val place=venue.find(title,trailingStart)?.value
            if(place!=null)title=title.removeSuffix(place).trim()
            if(title.count(Char::isLetter)<2)return@mapIndexedNotNull null
            val hasAction=action.containsMatchIn(title)
            if(!hasAction) {
                // 같은 표의 왼쪽 지역 표제를 이용한다. 다른 열의 온라인 구역과 섞지 않는다.
                val marker=source.lines.filter { it.text.startsWith('@') && it.left<line.left &&
                    line.left-it.left-it.width<line.height*6 && it.top<=line.top+line.height*.5 }
                    .maxByOrNull { it.top }
                val locality=marker?.let { mark ->
                    (listOf(mark.text)+mark.alternatives).map { it.removePrefix("@").trim() }
                        .firstOrNull { it in setOf("서울","포항","부산","대구","대전","광주","인천","울산","세종") }
                }
                if(locality==null && place==null)return@mapIndexedNotNull null
                title=listOfNotNull(title,locality,"설명회").joinToString(" ")
            }
            val found=KoreanDateParser.parse("$date ${match.value.replace("|","").replace("ㅣ","")}",today)
            if(found.start==null)return@mapIndexedNotNull null
            ExtractedEvent(title=title,startAt=found.start,endAt=null,timeSpecified=true,
                role=ScheduleRole.EVENT,source=ExtractedEvent.Source.REGEX,place=place,
                evidenceText="$date\n${line.text}",needsReview=line.requiresReview)
        }
    }
}
