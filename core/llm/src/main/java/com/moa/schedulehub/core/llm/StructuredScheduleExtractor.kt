package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 날짜 병합 셀과 강연 카드의 기하 구조를 이용한다. 원문에 없는 날짜·시각은 보충하지 않는다. */
internal object StructuredScheduleExtractor {
    private val leadingClock=Regex("^\\s*((?:오전|오후)?\\s*\\d{1,2}\\s*시(?:\\s*\\d{1,2}\\s*분)?|\\d{1,2}:\\d{2})\\s*(.+)$")
    private val sharedClock=Regex("[월화수목금토일](?:요일)?[)）\\s]*((?:\\d{1,2}[시사]|\\d{1,2}:\\d{2})\\s*[~〜–—-]\\s*(?:\\d{1,2}시|\\d{1,2}:\\d{2}))")
    private val affiliation=Regex("교수|학과장|소장|대학교|작가|대표|회장|부사장|디자이너|아티스트|박사")

    fun apply(source: RecognizedText, initial: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        if(source.lines.none { it.width>0 })return initial
        return series(source,dateRows(source,initial,today),today)
    }

    private fun dateRows(source: RecognizedText,initial:List<ExtractedEvent>,today:LocalDate): List<ExtractedEvent> {
        if(!Regex("설명회|프로그램|시간표").containsMatchIn(source.text))return initial
        val anchors=source.lines.filter { line -> dateOnly(line.text,today) }
        val groups=mutableListOf<MutableList<TextLine>>()
        anchors.sortedBy { it.left }.forEach { line ->
            val group=groups.firstOrNull { abs(it.first().left-line.left)<maxOf(it.first().height,line.height) }
            if(group==null)groups+=mutableListOf(line)else group+=line
        }
        val result=initial.toMutableList()
        groups.filter { it.size>=3 }.forEach { unsorted ->
            val group=unsorted.sortedBy { it.top }
            val nextColumn=groups.filter { it.first().left>group.first().left+group.first().width }
                .minOfOrNull { it.first().left } ?: Int.MAX_VALUE
            val clocks=source.lines.filter { line -> leadingClock.matches(line.text) &&
                line.left>=group.first().left+group.first().width && line.left<nextColumn &&
                line.top>=group.first().top-group.first().height*3 && line.top<=group.last().top+group.last().height*3 }
            if(clocks.size<3)return@forEach
            val dates=group.associateWith { KoreanDateParser.mentionedDates(it.text,today).single() }
            val added=mutableListOf<ExtractedEvent>()
            group.forEachIndexed { index,anchor ->
                val before=group.getOrNull(index-1)?.let { (centerY(it)+centerY(anchor))/2 } ?: (anchor.top-anchor.height*3).toDouble()
                val after=group.getOrNull(index+1)?.let { (centerY(it)+centerY(anchor))/2 } ?: (anchor.top+anchor.height*3).toDouble()
                clocks.filter { centerY(it)>=before && centerY(it)<after }.forEach { line ->
                    val match=leadingClock.matchEntire(line.text)!!
                    val title=match.groupValues[2].trim()
                    // '19시~21시'의 뒷 시각은 프로그램명이 아니다. 별도 시간표 처리가 맡는다.
                    if(Regex("^[~〜–—-]\\s*\\d").containsMatchIn(title))return@forEach
                    if(title.length<2 || !title.any(Char::isLetter))return@forEach
                    val found=KoreanDateParser.parse("${dates.getValue(anchor)} ${match.groupValues[1]}",today)
                    added+=ExtractedEvent(title=title,startAt=found.start,endAt=found.end,timeSpecified=true,
                        role=ScheduleRole.EVENT,source=ExtractedEvent.Source.REGEX,dateInherited=true,
                        evidenceText=anchor.text+"\n"+line.text,needsReview=anchor.requiresReview || line.requiresReview)
                }
            }
            if(added.size<3)return@forEach
            // '-'인 빈 행의 날짜와 원래 생성한 종일 후보는 시각표 행으로 대체한다.
            val days=dates.values.toSet()
            result.removeAll { e -> e.timeSpecified!=true && e.startAt?.toLocalDate() in days &&
                (e.endAt==null || e.endAt?.toLocalDate()==e.startAt?.toLocalDate()) &&
                e.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT) }
            result+=added
        }
        val allDates=anchors.flatMap { KoreanDateParser.mentionedDates(it.text,today) }.toSet()
        if(result.size>initial.size && allDates.size>=3)result.removeAll { e -> e.role==ScheduleRole.EVENT &&
            e.startAt?.toLocalDate()==allDates.minOrNull() && e.endAt?.toLocalDate()==allDates.maxOrNull() }
        return result
    }

    private fun series(source:RecognizedText,initial:List<ExtractedEvent>,today:LocalDate): List<ExtractedEvent> {
        if(!Regex("강연|마스터클래스|총\\s*\\d+\\s*강|교수").containsMatchIn(source.text))return initial
        // '목19사-21시'처럼 반대쪽에 시 단위가 명확한 범위만 시/사 오독을 정규화한다.
        val common=source.lines.mapNotNull { line -> sharedClock.find(line.text)?.groupValues?.get(1)
            ?.replace(Regex("(?<=\\d)사"),"시")?.replace(" ","")?.replace(Regex("[〜–—-]"),"~") }.distinct()
        if(common.size!=1)return initial
        val applicationDays=initial.filter { it.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) }
            .mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val cards=source.lines.filter { line ->
            val dates=KoreanDateParser.mentionedDates(line.text,today)
            dates.size==1 && dates.single() !in applicationDays && !ActivityExtractor.hasTime(line.text) &&
                !ScheduleSemantics.nonEvent(line.text) && ScheduleSemantics.role(line.text)==ScheduleRole.UNKNOWN }
        if(cards.size<3)return initial
        val bottom=source.lines.maxOf { it.top+it.height }
        val added=cards.mapNotNull { anchor ->
            val right=cards.filter { it!==anchor && abs(it.top-anchor.top)<anchor.height*1.5 && it.left>anchor.left+anchor.height }
                .minOfOrNull { it.left-anchor.height*.25 } ?: Double.MAX_VALUE
            val nextTop=cards.filter { it.top>anchor.top+anchor.height && abs(it.left-anchor.left)<anchor.height*2 }
                .minOfOrNull { it.top } ?: bottom
            val body=source.lines.filter { line -> line!==anchor && line.top>=anchor.top+anchor.height*.8 &&
                line.top<minOf(nextTop.toDouble(),anchor.top+anchor.height*7.0) &&
                line.left>=anchor.left-anchor.height*.5 && line.left<right &&
                abs(line.left-anchor.left)<anchor.height*2 && !line.text.startsWith('#') &&
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() }
                .sortedBy { it.top }
            val affiliationBottom=body.filter { affiliation.containsMatchIn(it.text) }
                .maxOfOrNull { it.top+it.height } ?: anchor.top+anchor.height
            val titleLines=body.filter { it.top>=affiliationBottom-2 && it.height>=anchor.height*.65 &&
                !affiliation.containsMatchIn(it.text) && !Regex("^신청|^수강|^문의|^정원|https?://|#").containsMatchIn(it.text) }
            val consecutive=mutableListOf<TextLine>()
            for(line in titleLines) {
                val previous=consecutive.lastOrNull()
                if(previous!=null && line.top-previous.top-previous.height>maxOf(previous.height,line.height)*1.2)break
                consecutive+=line
                if(consecutive.size==3)break
            }
            val title=consecutive.joinToString(" ") { it.text }.trim()
            if(title.length !in 3..120)return@mapNotNull null
            val day=KoreanDateParser.mentionedDates(anchor.text,today).single()
            val found=KoreanDateParser.parse("$day ${common.single()}",today)
            ExtractedEvent(title=title,startAt=found.start,endAt=found.end,timeSpecified=true,role=ScheduleRole.EVENT,
                source=ExtractedEvent.Source.REGEX,evidenceText=anchor.text+"\n"+title+"\n"+common.single(),
                needsReview=anchor.requiresReview || consecutive.any { it.requiresReview })
        }
        if(added.size<3)return initial
        val days=added.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val allDays=cards.flatMap { KoreanDateParser.mentionedDates(it.text,today) }.toSet()
        return initial.filterNot { e -> e.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT) &&
            ((e.startAt?.toLocalDate() in days && e.endAt==null && e.timeSpecified!=true) ||
                (e.startAt?.toLocalDate()==allDays.minOrNull() && e.endAt?.toLocalDate()==allDays.maxOrNull())) }+added
    }

    private fun dateOnly(text:String,today:LocalDate):Boolean {
        val parsed=KoreanDateParser.parse(text,today)
        if(parsed.start==null || parsed.matchedRanges.size!=1 || ActivityExtractor.hasTime(text))return false
        val rest=text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）월화수목금토일요일]"),"")
        return rest.isEmpty()
    }
    private fun centerY(line:TextLine)=line.top+line.height/2.0
}
