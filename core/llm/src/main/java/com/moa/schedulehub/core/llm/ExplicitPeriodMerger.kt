package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.ScheduleRole
import java.time.LocalTime

/** 따로 적힌 '접수 시작/접수 마감' 한 쌍만 묶는다. 다른 차수나 이미 있는 기간에는 적용하지 않는다. */
internal object ExplicitPeriodMerger {
    fun apply(events:List<ExtractedEvent>):List<ExtractedEvent> {
        return events.groupBy { ScheduleSemantics.registrationTier(it.title.orEmpty()) }.values.flatMap {
            joinBoundaries(refinePrintedDeadline(corroborateBanner(corroborateEndOnlyBanner(it))))
        }
    }
    /** 숫자만 있는 유일한 기간과 별도 접수 마감이 같은 끝을 명시한 경우. 본행사 기간은 건드리지 않는다. */
    private fun corroborateEndOnlyBanner(events:List<ExtractedEvent>):List<ExtractedEvent> {
        val banners=events.filter { (it.role==ScheduleRole.UNKNOWN || (it.role==ScheduleRole.EVENT && it.title=="행사")) && it.startAt!=null && it.endAt!=null &&
            it.startAt?.toLocalDate()!=it.endAt?.toLocalDate() &&
            it.evidenceText.orEmpty().matches(Regex("[0-9./:：\\s()（）월화수목금토일년요일시분오전후~〜–—-]+")) }
        if(banners.size!=1)return events
        val banner=banners.single()
        val deadlines=events.filter { it.role==ScheduleRole.APPLICATION && it.startAt!=null &&
            (it.endAt==null || it.endAt?.toLocalDate()==it.startAt?.toLocalDate()) &&
            Regex("(?:접수|신청|모집)\\s*마감|(?:접수|신청|모집)(?:\\s*기간)?\\s*[:：]?\\s*[~〜]|DUE\\s*DATE",RegexOption.IGNORE_CASE).containsMatchIn(it.evidenceText.orEmpty()) &&
            it.startAt?.toLocalDate()==banner.endAt?.toLocalDate() }
        if(deadlines.size!=1)return events
        val deadline=deadlines.single()
        if(events.any { it!==deadline && it.role==ScheduleRole.APPLICATION })return events
        return events.filterNot { it===banner || it===deadline }+banner.copy(title="접수 기간",role=ScheduleRole.APPLICATION,
            endAt=if(deadline.timeSpecified==true)deadline.endAt ?: deadline.startAt else banner.endAt,
            timeSpecified=banner.timeSpecified==true || deadline.timeSpecified==true,
            evidenceText=banner.evidenceText+"\n"+deadline.evidenceText,needsReview=banner.needsReview || deadline.needsReview)
    }
    /** 무표제 큰 배너의 양 끝과 아래 접수 시작/마감이 모두 일치할 때만 접수 기간으로 확정한다. */
    private fun corroborateBanner(events:List<ExtractedEvent>):List<ExtractedEvent> {
        val applications=events.filter { it.role==ScheduleRole.APPLICATION && it.startAt!=null &&
            (it.endAt==null || it.endAt?.toLocalDate()==it.startAt?.toLocalDate()) }
        if(applications.size!=2)return events
        fun compact(e:ExtractedEvent)=e.evidenceText.orEmpty().replace(Regex("\\s+"),"")
        val begin=applications.singleOrNull { Regex("공고[·/및]*접수|접수시작|신청시작").containsMatchIn(compact(it)) } ?: return events
        val end=applications.singleOrNull { Regex("접수마감|신청마감").containsMatchIn(compact(it)) } ?: return events
        if(begin===end || applications.any { Regex("\\d+차|시즌|추가|연장|부문|전형").containsMatchIn(compact(it)) })return events
        val banners=events.filter { e -> e.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) &&
            e.startAt?.toLocalDate()==begin.startAt?.toLocalDate() && e.endAt?.toLocalDate()==end.startAt?.toLocalDate() &&
            e.startAt?.toLocalDate()!=e.endAt?.toLocalDate() &&
            !Regex("본선|결선|개최|행사기간|대회기간|활동기간|일시|교육").containsMatchIn(compact(e)) }
        if(banners.size!=1)return events
        val banner=banners.single()
        return events.filterNot { it===begin || it===end || it===banner }+banner.copy(title="접수 기간",role=ScheduleRole.APPLICATION,
            needsReview=banner.needsReview || begin.needsReview || end.needsReview,
            evidenceText=listOf(banner,begin,end).joinToString("\n") { it.evidenceText.orEmpty() })
    }
    private fun refinePrintedDeadline(events:List<ExtractedEvent>):List<ExtractedEvent> = events.map { range ->
        if(range.role !in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) || range.endAt==null || range.timeSpecified==true)return@map range
        val deadlines=events.filter { it!==range && it.role==range.role && it.startAt!=null && it.timeSpecified==true &&
            (it.endAt==null || it.endAt==it.startAt) && Regex("마감|까지").containsMatchIn(it.evidenceText.orEmpty()) &&
            (it.startAt?.let { time -> if(time.toLocalTime()==LocalTime.MIDNIGHT)time.minusDays(1)else time })?.toLocalDate()==range.endAt?.toLocalDate() }
        if(deadlines.map { it.startAt }.distinct().size!=1)range else range.copy(endAt=deadlines.first().startAt,
            timeSpecified=true,needsReview=range.needsReview || deadlines.any { it.needsReview },
            evidenceText=range.evidenceText+"\n"+deadlines.joinToString("\n") { it.evidenceText.orEmpty() })
    }
    private fun joinBoundaries(events:List<ExtractedEvent>):List<ExtractedEvent> {
        val applications=events.filter { it.role==ScheduleRole.APPLICATION }
        if(applications.size!=2)return events
        fun compact(e:ExtractedEvent)=e.evidenceText.orEmpty().replace(Regex("\\s+"),"")
        val start=applications.singleOrNull { Regex("접수시작|신청시작").containsMatchIn(compact(it)) } ?: return events
        val end=applications.singleOrNull { Regex("접수마감|신청마감").containsMatchIn(compact(it)) } ?: return events
        if(start===end || listOf(start,end).any { Regex("\\d+차|시즌|추가|연장").containsMatchIn(compact(it)) })return events
        val startAt=start.startAt ?: return events
        val endAt=end.endAt ?: end.startAt?.let { if(end.timeSpecified==true)it else it.with(LocalTime.of(23,59)) } ?: return events
        if(!endAt.isAfter(startAt) || (start.endAt!=null && start.endAt?.toLocalDate()!=startAt.toLocalDate()))return events
        return events.filterNot { it===start || it===end }+start.copy(title="접수 기간",endAt=endAt,
            timeSpecified=start.timeSpecified==true || end.timeSpecified==true,
            needsReview=start.needsReview || end.needsReview,evidenceText=start.evidenceText+"\n"+end.evidenceText)
    }
}
