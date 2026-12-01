package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 날짜와 부문 열이 반복되는 표에서 이미 추출한 일정 이름을 구체화한다. 날짜를 새로 만들지 않는다. */
internal object DivisionScheduleRows {
    private val divisionHeaders=setOf("부문","참가부문","경연부문")
    private val dateHeaders=setOf("본선일","본선일자","결선일","경연일","경연일자","행사일","일정","일시","날짜")
    private val genericNames=setOf("본선","본선일","결선","행사","일시","일정","날짜","경연")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val changes=mutableMapOf<ExtractedEvent,MutableList<ExtractedEvent>>()
        val names=source.lines.filter { it.width>0 && it.height>0 && it.text.trim() in divisionHeaders }
        val dates=source.lines.filter { it.width>0 && it.height>0 && it.text.trim() in dateHeaders }
        for(nameHeader in names)for(dateHeader in dates) {
            if(abs(nameHeader.top-dateHeader.top)>minOf(nameHeader.height,dateHeader.height)*.6 ||
                nameHeader.left<=dateHeader.left+dateHeader.width ||
                nameHeader.left-dateHeader.left-dateHeader.width>maxOf(nameHeader.height,dateHeader.height)*6)continue
            val rows=source.lines.mapNotNull { line ->
                if(line.width<=0 || line.height<=0 || line.top<=dateHeader.top+dateHeader.height ||
                    line.top-dateHeader.top>dateHeader.height*12 || abs(line.left-dateHeader.left)>dateHeader.height)return@mapNotNull null
                val parsed=KoreanDateParser.parse(line.text,today)
                val day=parsed.start?.toLocalDate() ?: return@mapNotNull null
                if(parsed.end!=null || parsed.matchedRanges.size!=1 || ActivityExtractor.hasTime(line.text))return@mapNotNull null
                if(line.text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）월화수목금토일요일]"),"").isNotEmpty())return@mapNotNull null
                val name=source.lines.singleOrNull { label -> label.width>0 && label.height>0 &&
                    abs(label.left-nameHeader.left)<=nameHeader.height*.7 &&
                    abs(label.top+label.height/2.0-line.top-line.height/2.0)<=maxOf(label.height,line.height)*.8 &&
                    label.text.trim().matches(Regex("[가-힣A-Za-z][가-힣A-Za-z ·/-]{1,19}")) }
                    ?: return@mapNotNull null
                Triple(line,name,day)
            }
            if(rows.size<2 || rows.map { it.second.text }.distinct().size<2)continue
            val phase=dateHeader.text.trim().removeSuffix("일자").removeSuffix("일")
            for(event in events) {
                if(event.role!=ScheduleRole.EVENT || event.title !in genericNames || event.timeSpecified==true || event.startAt==null ||
                    (event.endAt!=null && event.endAt?.toLocalDate()!=event.startAt?.toLocalDate()))continue
                val existingPhase=event.title.orEmpty().removeSuffix("일")
                if(existingPhase in setOf("본선","결선","경연") && existingPhase!=phase)continue
                val matches=rows.filter { it.third==event.startAt?.toLocalDate() }
                if(matches.size>1) { changes.getOrPut(event){mutableListOf()}+=event.copy(needsReview=true);continue }
                val (dateLine,label,_)=matches.singleOrNull() ?: continue
                val name=label.text.trim().removeSuffix("부문")+"부문"
                changes.getOrPut(event){mutableListOf()}+=event.copy(title="$name $phase",evidenceText=listOf(event.evidenceText.orEmpty(),
                    "${dateHeader.text} ${dateLine.text}","$name $phase ${dateLine.text}").filter(String::isNotBlank).distinct().joinToString("\n"),
                    needsReview=event.needsReview || dateLine.requiresReview || label.requiresReview || nameHeader.requiresReview || dateHeader.requiresReview)
            }
        }
        return events.map { event ->
            val options=changes[event].orEmpty()
            if(options.isEmpty())event else if(options.map { it.title }.distinct().size!=1)event.copy(needsReview=true)
            else options.first().copy(needsReview=options.any { it.needsReview })
        }
    }
}
