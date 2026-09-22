package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate

/** '행사 당일' 현장접수는 본행사가 하나로 확정될 때만 날짜를 공유한다. */
internal object OnsiteRegistrationExtractor {
    private val registration=Regex("도착\\s*(?:및|&)\\s*접수|현장\\s*(?:접수|등록)")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val main=events.singleOrNull { it.role==ScheduleRole.EVENT && it.timeSpecified==true && !it.dateInherited &&
            it.startAt!=null && it.endAt!=null && it.startAt?.toLocalDate()==it.endAt?.toLocalDate() } ?: return events
        val day=main.startAt!!.toLocalDate()
        val additions=source.lines.mapIndexedNotNull { index,line ->
            if(!Regex("행사\\s*당일").containsMatchIn(line.text) ||
                KoreanDateParser.mentionedDates(line.text,today).isNotEmpty())return@mapIndexedNotNull null
            val next=source.lines.getOrNull(index+1)?.takeIf { other -> registration.containsMatchIn(other.text) &&
                (line.width==0 || (other.top>=line.top && other.top-line.top<=line.height*1.5 &&
                    minOf(line.left+line.width,other.left+other.width)-maxOf(line.left,other.left)>=minOf(line.width,other.width)*.7)) }
            if(!registration.containsMatchIn(line.text) && next==null)return@mapIndexedNotNull null
            val original=KoreanDateParser.parse("$day ${line.text}",today)
            fun valid(value:KoreanDateParser.Found)=value.start!=null && value.end!=null &&
                value.end.isAfter(value.start) && !value.end.isAfter(main.endAt)
            val choice=if(valid(original))line.text to original else {
                // 같은 시작 시각이고, 다른 OCR의 끝이 본행사 시작 시각과도 일치할 때만 채택한다.
                // '3:00'을 근거 없이 '13:00'으로 바꾸거나 야간 시각을 다음 날로 넘기지 않는다.
                line.alternatives.map { it to KoreanDateParser.parse("$day $it",today) }
                    .filter { (_,found) -> valid(found) && found.start==original.start && found.end==main.startAt }
                    .distinctBy { it.second.start to it.second.end }.singleOrNull()
            } ?: return@mapIndexedNotNull null
            val found=choice.second
            main.copy(title="현장 접수",startAt=found.start,endAt=found.end,dateInherited=true,
                evidenceText=listOf("$day ${choice.first}",next?.text).filterNotNull().joinToString("\n"),
                needsReview=main.needsReview || line.requiresReview || next?.requiresReview==true)
        }
        return events+additions.filter { a -> events.none { it.role==a.role && it.startAt==a.startAt && it.endAt==a.endAt } }
    }
}
