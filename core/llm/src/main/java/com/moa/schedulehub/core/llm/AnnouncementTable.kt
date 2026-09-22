package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** '합격발표' 아래 서류/면접/최종 행이 반복된 표. 부모 표제와 행 이름을 함께 남긴다. */
internal object AnnouncementTable {
    fun apply(source:RecognizedText, initial:List<ExtractedEvent>, today:LocalDate):List<ExtractedEvent> {
        val result=initial.toMutableList()
        val rowName=Regex("서류|면접|최종|\\d+차")
        for(header in source.lines.filter { it.width>0 &&
            it.text.replace(Regex("\\s+"),"").matches(Regex("합격자?발표|결과발표|선발결과")) }) {
            val rows=source.lines.mapNotNull { line ->
                val center=line.left+line.width/2
                if(line.top<header.top+header.height*.8 || line.top-header.top>header.height*4.5 ||
                    center !in (header.left-header.height)..(header.left+header.width+header.height))return@mapNotNull null
                val found=KoreanDateParser.parse(line.text,today)
                if(found.start==null || found.end!=null || ActivityExtractor.hasTime(line.text))return@mapNotNull null
                val prefix=line.text.take(found.matchedRanges.firstOrNull()?.first ?: 0).trim(' ',':','：','|')
                val label=prefix.takeIf { rowName.matches(it) } ?: source.lines.filter { peer ->
                    rowName.matches(peer.text.trim()) && peer.left+peer.width<=line.left &&
                        line.left-peer.left-peer.width<=line.height &&
                        abs(peer.top+peer.height/2-line.top-line.height/2)<=line.height*.5
                }.singleOrNull()?.text?.trim() ?: return@mapNotNull null
                Triple(line,label,found.start)
            }
            if(rows.size<2 || rows.map { it.second }.distinct().size!=rows.size)continue
            for((line,label,start) in rows) {
                val old=result.filter { e -> e.startAt==start && e.endAt==null && e.timeSpecified!=true &&
                    e.role in setOf(ScheduleRole.ANNOUNCEMENT,ScheduleRole.INTERVIEW,ScheduleRole.UNKNOWN) &&
                    e.evidenceText.orEmpty().contains(line.text.replace("|","").replace(Regex("\\s+")," ").trim()) }
                // Layout may already have removed the row separator; match the printed date span as well.
                val range=KoreanDateParser.parse(line.text,today).matchedRanges.firstOrNull() ?: continue
                val dateText=line.text.substring(range)
                val matched=(old+result.filter { e -> e.startAt==start && e.endAt==null && e.timeSpecified!=true &&
                    e.role in setOf(ScheduleRole.ANNOUNCEMENT,ScheduleRole.INTERVIEW,ScheduleRole.UNKNOWN) &&
                    e.evidenceText.orEmpty().contains(dateText) }).distinct()
                if(matched.isEmpty())continue
                result.removeAll(matched.toSet())
                result+=matched.first().copy(title="$label ${header.text}",role=ScheduleRole.ANNOUNCEMENT,
                    needsReview=matched.any { it.needsReview } || label=="면접" || line.requiresReview || header.requiresReview,
                    evidenceText="${header.text}\n$label ${line.text}")
            }
        }
        return result
    }
}
