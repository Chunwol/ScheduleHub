package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.ScheduleRole
import java.time.LocalDate

/** '기존 A에서 B까지 연장'은 새 접수 두 건이 아니라 기존 마감 변경 안내다. 원문은 그대로 둔다. */
internal object DeadlineRevision {
    fun apply(events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val result=events.toMutableList()
        for(evidence in events.mapNotNull { it.evidenceText }.distinct()) {
            if(!Regex("기존.*에서.*까지.*(?:연장|변경)").containsMatchIn(evidence))continue
            val dates=KoreanDateParser.datesWithRanges(evidence,today)
            if(dates.size!=2)continue
            val old=dates.first().first;val updated=dates.last().first
            if(old==updated)continue
            val affected=events.filter { it.evidenceText==evidence && it.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) }
            val roles=affected.map { it.role }.distinct()
            if(roles.size!=1)continue
            val role=roles.single()
            val target=events.any { it.evidenceText!=evidence && it.role==role &&
                (it.endAt ?: it.startAt)?.toLocalDate()==updated }
            if(target)result.removeAll(affected.toSet())
            else result.removeAll(affected.filter { it.startAt?.toLocalDate()==old }.toSet())
        }
        return result
    }
}
