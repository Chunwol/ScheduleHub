package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** '행사 / 일정' 열이 반복되는 표에서 행사명을 보존한다. 가까운 본문은 표로 취급하지 않는다. */
internal object NamedEventRows {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val names=source.lines.filter { it.width>0 && it.text.trim() in setOf("행사","행사명") }
        val dates=source.lines.filter { it.width>0 && it.text.trim() in setOf("일정","일시","행사일정") }
        val changes=mutableMapOf<ExtractedEvent,ExtractedEvent>()
        for(nameHeader in names)for(dateHeader in dates) {
            if(dateHeader.left<=nameHeader.left+nameHeader.width ||
                abs(nameHeader.top-dateHeader.top)>maxOf(nameHeader.height,dateHeader.height)*.5)continue
            val rows=source.lines.mapNotNull { line ->
                if(line.top<=dateHeader.top+dateHeader.height || line.top-dateHeader.top>dateHeader.height*12 ||
                    abs(line.left-dateHeader.left)>dateHeader.height || KoreanDateParser.mentionedDates(line.text,today).isEmpty())return@mapNotNull null
                val label=source.lines.singleOrNull { candidate ->
                    candidate.left>=nameHeader.left-nameHeader.height && candidate.left+candidate.width<line.left &&
                        abs(candidate.left-nameHeader.left)<=nameHeader.height &&
                        abs(candidate.top+candidate.height/2.0-line.top-line.height/2.0)<=maxOf(candidate.height,line.height)*.55 &&
                        candidate.text.any(Char::isLetter) && KoreanDateParser.mentionedDates(candidate.text,today).isEmpty()
                } ?: return@mapNotNull null
                line to label
            }
            if(rows.size<2)continue
            for((dateLine,nameLine) in rows) {
                val name=nameLine.text.trim().replace(Regex("^[①-⑳❶-❿]+\\s*"),"")
                if(name.length !in 2..80 || ScheduleSemantics.nonEvent(name))continue
                val date=KoreanDateParser.parse(dateLine.text,today)
                for(event in events) {
                    if(event.role !in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT) ||
                        event.title !in setOf("행사","일시","일정","날짜",nameLine.text,name) ||
                        event.startAt!=date.start || event.endAt!=date.end ||
                        !event.evidenceText.orEmpty().contains(dateLine.text))continue
                    changes[event]=event.copy(title=name,role=ScheduleRole.EVENT,evidenceText="$name\n${dateLine.text}")
                }
            }
        }
        return events.map { changes[it] ?: it }
    }
}
