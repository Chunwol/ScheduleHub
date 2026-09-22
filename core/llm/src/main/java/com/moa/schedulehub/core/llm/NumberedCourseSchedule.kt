package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 회차/일시 표와 별도 교육기간의 공통 시각을 연결한다. 표에 없는 회차는 만들지 않는다. */
internal object NumberedCourseSchedule {
    private val ordinal=Regex("^(\\d{1,2})회$")
    private val clockRange=Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private data class Row(val number:Int,val label:TextLine,val date:TextLine,val day:LocalDate)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val lines=source.lines
        for(header in lines.filter { it.text.trim()=="회차" && it.width>0 }) {
            val dateHeader=lines.singleOrNull { it.text.trim() in setOf("일시","일정","날짜") &&
                it.left>header.left && abs(center(it)-center(header))<=maxOf(it.height,header.height) } ?: continue
            val rows=lines.mapNotNull { label ->
                val number=ordinal.matchEntire(label.text.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                if(label.top<=header.top || abs(label.left+label.width/2.0-header.left-header.width/2.0)>header.height*2)return@mapNotNull null
                val date=lines.singleOrNull { d ->
                    abs(d.left+d.width/2.0-dateHeader.left-dateHeader.width/2.0)<=dateHeader.height*2 &&
                        abs(center(d)-center(label))<=maxOf(d.height,label.height)*.7 &&
                        KoreanDateParser.mentionedDates(d.text,today).size==1 && !ActivityExtractor.hasTime(d.text) }
                    ?: return@mapNotNull null
                Row(number,label,date,KoreanDateParser.mentionedDates(date.text,today).single())
            }.sortedBy { it.number }
            if(rows.size<3 || rows.map { it.number }!=(1..rows.size).toList() || rows.map { it.day }.distinct().size!=rows.size)continue
            val common=lines.filter { line ->
                val found=KoreanDateParser.parse(line.text,today)
                KoreanDateParser.mentionedDates(line.text,today).size==2 &&
                    found.start?.toLocalDate()==rows.minOf { it.day } && found.end?.toLocalDate()==rows.maxOf { it.day } &&
                    clockRange.containsMatchIn(line.text) &&
                    (line.text.contains("교육기간") || lines.any { label ->
                        label.text.replace(" ","") in setOf("교육기간","강의기간","교육일정") &&
                            label.left<line.left && line.left-label.left-label.width<=label.height*4 &&
                            abs(center(label)-center(line))<=maxOf(label.height,line.height) })
            }.singleOrNull() ?: continue
            val count=Regex("(?:총\\s*|/\\s*)(\\d{1,3})\\s*회").find(common.text)?.groupValues?.get(1)?.toIntOrNull()
            if(count!=null && count!=rows.size)continue
            val period=KoreanDateParser.parse(common.text,today)
            val clock=clockRange.find(common.text.substring(period.matchedRanges.last().last+1))?.value ?: continue
            val template=events.firstOrNull { it.role==ScheduleRole.EDUCATION &&
                it.startAt?.toLocalDate()==rows.first().day } ?: ExtractedEvent()
            val added=rows.map { row ->
                val time=KoreanDateParser.parse("${row.day} $clock",today)
                template.copy(title=row.label.text.trim(),role=ScheduleRole.EDUCATION,startAt=time.start,endAt=time.end,
                    source=ExtractedEvent.Source.REGEX,timeSpecified=true,dateInherited=true,
                    evidenceText="${row.label.text}\n${row.date.text}\n${common.text}",
                    needsReview=row.label.requiresReview || row.date.requiresReview || common.requiresReview ||
                        PrintedWeekdayGuard.conflicts(row.date.text,today))
            }
            val days=rows.map { it.day }.toSet()
            return events.filterNot { event ->
                event.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT,ScheduleRole.EDUCATION) &&
                    ((event.timeSpecified!=true && event.endAt==null && event.startAt?.toLocalDate() in days) ||
                        (event.role==ScheduleRole.EDUCATION && event.startAt?.toLocalDate()==period.start?.toLocalDate() &&
                            event.endAt?.toLocalDate()==period.end?.toLocalDate()))
            }+added
        }
        return events
    }
    private fun center(line:TextLine)=line.top+line.height/2.0
}
