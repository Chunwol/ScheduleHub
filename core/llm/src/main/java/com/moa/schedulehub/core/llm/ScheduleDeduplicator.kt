package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.ScheduleRole

/** 큰 날짜 배너·본문 접수표·우편 도착 안내에 반복된 같은 접수 기간을 한 번만 남긴다. */
internal object ScheduleDeduplicator {
    private val genericEventTitles = setOf("행사", "일시", "일자", "대회 기간", "행사기간", "행사 기간", "행사당일")
    // 일반/학생/얼리버드 등록은 같은 마감이라도 서로 다른 대상이다.
    fun distinct(events:List<ExtractedEvent>):List<ExtractedEvent> = events
        .groupBy { ScheduleSemantics.registrationTier(it.title.orEmpty()) }
        .values.flatMap(::distinctSameScope)
        .groupBy { listOf(it.role,it.startAt,it.endAt,it.timeSpecified,it.dateInherited) }.values.flatMap { group ->
            if(group.size>1 && group.first().role==ScheduleRole.EVENT && group.first().startAt!=null &&
                group.all { it.title in genericEventTitles }) {
                val selected=group.maxBy { if(it.title.orEmpty().contains("기간"))2 else if(it.title=="행사당일")1 else 0 }
                listOf(selected.copy(needsReview=group.any { it.needsReview },
                    evidenceText=group.mapNotNull { it.evidenceText }.distinct().joinToString("\n")))
            } else group
        }
    private fun distinctSameScope(events:List<ExtractedEvent>):List<ExtractedEvent> = events.filter { item ->
        !coveredByNamedApplicationPeriods(item,events) &&
        // 한영 병기에서 의미가 같은 일반 '결과 발표'만 더 구체적인 번역 표제와 합친다.
        !(item.role==ScheduleRole.ANNOUNCEMENT && item.title in setOf("결과 발표","결과발표") &&
            events.count { other -> other!==item && other.role==item.role && other.startAt==item.startAt && other.endAt==item.endAt &&
                other.timeSpecified==item.timeSpecified && other.title in setOf("온라인심사발표","최종심사발표") &&
                Regex("Online|Final",RegexOption.IGNORE_CASE).containsMatchIn(other.evidenceText.orEmpty()) }==1) &&
        // 깨진 배너의 날짜 조각만 남은 제목은 완전한 본문 기간의 끝을 또 만들지 않는다.
        // 다른 문자나 단계명이 남아 있으면 별도 일정일 수 있어 보존한다.
        !(item.role==ScheduleRole.UNKNOWN && item.timeSpecified!=true &&
            item.title.orEmpty().matches(Regex("[0-9\\s.()/~〜–—년월일-]+")) &&
            item.startAt?.toLocalDate()==item.endAt?.toLocalDate() && events.any { other ->
                other!==item && other.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) &&
                    other.endAt!=null && other.startAt?.toLocalDate()!=other.endAt?.toLocalDate() &&
                    other.endAt?.toLocalDate()==item.startAt?.toLocalDate() }) &&
        // 제출 마감과 같은 시각을 반복한 '신청한 작품 수정 가능' 안내는 별도 접수가 아니다.
        !(item.role==ScheduleRole.APPLICATION && Regex("수정(?:할\\s*수|\\s*가능)").containsMatchIn(item.evidenceText.orEmpty()) &&
            events.any { other -> other!==item && other.role==ScheduleRole.SUBMISSION && other.startAt==item.startAt &&
                other.endAt==item.endAt && other.timeSpecified==item.timeSpecified &&
                Regex("제출\\s*마감").containsMatchIn(other.evidenceText.orEmpty()) }) &&
        // 축제 배너의 날짜와 별도 '행사 날짜' 카드가 같은 날을 가리키면 시각이 있는 카드를 남긴다.
        !(item.role==ScheduleRole.EVENT && item.timeSpecified!=true && item.endAt==null && item.title.orEmpty().contains("축제") &&
            events.count { other -> other!==item && other.role==ScheduleRole.EVENT && other.timeSpecified==true &&
                other.startAt?.toLocalDate()==item.startAt?.toLocalDate() && other.title=="행사 날짜" }==1) &&
        // 공고부터 작품접수 마감까지의 무표제 요약 범위는 이미 있는 세부 단계와 중복이다.
        !(item.role==ScheduleRole.UNKNOWN && item.startAt!=null && item.endAt!=null && item.timeSpecified!=true &&
            events.any { it!==item && it.role==ScheduleRole.NOTICE && it.startAt==item.startAt && it.endAt==null } &&
            events.any { it!==item && it.role==ScheduleRole.SUBMISSION && it.endAt==item.endAt &&
                it.startAt?.isAfter(item.startAt)==true }) &&
        // 여러 장짜리 안내에서 같은 예선 기간을 '온라인 예선'과 '예선 접수'로 반복한 경우.
        !(item.role==ScheduleRole.EVENT && item.title in setOf("예선","본선","최종결선") && events.any { other ->
            other!==item && other.role==ScheduleRole.APPLICATION && other.startAt==item.startAt &&
                other.endAt==item.endAt && other.timeSpecified==item.timeSpecified &&
                listOf("예선","본선","결선").any { phase -> item.evidenceText.orEmpty().contains(phase) &&
                    other.evidenceText.orEmpty().replace(" ","").contains("${phase}접수") } }) &&
        // 요약의 '결선 발표'와 같은 날 상세 '최종 PT 및 시상'은 구체적인 쪽을 남긴다.
        !(item.role==ScheduleRole.EVENT && item.title=="최종결선" &&
            item.evidenceText.orEmpty().replace(" ","").contains("결선발표") && events.count { other ->
                other!==item && other.role==item.role && other.startAt==item.startAt && other.endAt==item.endAt &&
                    other.timeSpecified==item.timeSpecified &&
                    Regex("최종PT(?:발표)?(?:및|[·/])시상",RegexOption.IGNORE_CASE).containsMatchIn(other.evidenceText.orEmpty().replace(" ","")) }==1) &&
        // 같은 이름의 발대식/교육을 참석조건에서 날짜만 반복한 경우 정확한 시각의 항목을 남긴다.
        !(item.role in setOf(ScheduleRole.EVENT,ScheduleRole.EDUCATION) && item.timeSpecified!=true &&
            item.startAt!=null && item.endAt==null && !item.title.isNullOrBlank() &&
            events.count { other -> other!==item && other.role==item.role && other.title==item.title &&
                other.timeSpecified==true && other.startAt?.toLocalDate()==item.startAt?.toLocalDate() }==1) &&
        // 본문의 프로젝트 기간과 절차표의 같은 프로젝트 개시는 한 활동의 반복이다.
        !(item.role==ScheduleRole.EVENT && item.endAt==null && item.timeSpecified!=true &&
            Regex("프로젝트").containsMatchIn(item.evidenceText.orEmpty()) && events.any { other ->
                other!==item && other.role==ScheduleRole.EVENT && other.endAt!=null &&
                    other.startAt==item.startAt && other.evidenceText.orEmpty().replace(" ","").contains("프로젝트기간") }) &&
        // 한 포스터에서 같은 날의 필수 참석 안내가 정확한 시각의 본행사를 반복한 경우.
        !(item.role==ScheduleRole.EVENT && item.timeSpecified!=true && item.startAt!=null &&
            (item.endAt==null || item.endAt?.toLocalDate()==item.startAt?.toLocalDate()) &&
            Regex("참석").containsMatchIn(item.evidenceText.orEmpty()) &&
            events.count { other -> other.role==ScheduleRole.EVENT && other.timeSpecified==true &&
                other.startAt?.toLocalDate()==item.startAt?.toLocalDate() }==1) &&
        // 날짜만 쓴 배너보다 같은 역할·기간에 마감 시각까지 적힌 본문을 남긴다.
        !(item.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) && item.timeSpecified!=true &&
            item.endAt!=null && events.any { other -> other!==item && other.role==item.role &&
                other.timeSpecified==true && !other.needsReview &&
                other.startAt?.toLocalDate()==item.startAt?.toLocalDate() &&
                other.endAt?.let { end -> if(end.toLocalTime()==java.time.LocalTime.MIDNIGHT)end.minusDays(1)else end }?.toLocalDate()==item.endAt?.toLocalDate() }) &&
        !(item.role==ScheduleRole.EVENT && item.title in genericEventTitles && events.any { other ->
            other!==item && other.role==ScheduleRole.EVENT && !other.title.isNullOrBlank() &&
                other.title !in genericEventTitles && other.dateInherited==item.dateInherited &&
                other.startAt==item.startAt && other.endAt==item.endAt
        }) &&
        !(item.role==ScheduleRole.UNKNOWN && events.any { other ->
            other!==item && other.role!=ScheduleRole.UNKNOWN && other.startAt==item.startAt && other.endAt==item.endAt
        }) &&
        // 배너의 날짜만 반복된 조각은 이미 근거가 있는 기간의 시작/끝을 새 일정으로 만들지 않는다.
        !((item.role==ScheduleRole.UNKNOWN || (item.role==ScheduleRole.EVENT && item.title in genericEventTitles)) && item.endAt==null && item.timeSpecified!=true &&
            item.evidenceText.orEmpty().matches(Regex("[0-9./\\s()（）월화수목금토일년요일-]+")) && events.any { other ->
                other!==item && other.role==ScheduleRole.EVENT && other.endAt!=null &&
                    item.startAt?.toLocalDate() in listOf(other.startAt?.toLocalDate(),other.endAt?.toLocalDate()) }) &&
        // 깨진 종료일이 다른 완전한 접수 기간과 같은 시작일이면 불완전 중복만 제외한다.
        !(item.role==ScheduleRole.APPLICATION && item.needsReview && item.endAt==null && events.any { other ->
            other!==item && other.role==item.role && other.startAt==item.startAt && other.endAt!=null && !other.needsReview }) &&
        events.none { other -> other!==item && other.startAt!=null && other.endAt!=null &&
            other.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) && when {
                item.role==other.role && item.endAt==null && item.timeSpecified!=true && !item.needsReview &&
                    item.startAt?.toLocalDate()==other.endAt?.toLocalDate() &&
                    other.startAt?.toLocalDate()!=other.endAt?.toLocalDate() &&
                    Regex("마감").containsMatchIn(item.evidenceText.orEmpty()) -> true
                item.role==other.role && item.startAt?.toLocalDate()==other.endAt?.toLocalDate() &&
                    item.endAt?.toLocalDate()==item.startAt?.toLocalDate() && other.startAt?.toLocalDate()!=other.endAt?.toLocalDate() -> true
                item.role==ScheduleRole.UNKNOWN && item.endAt==null && item.timeSpecified!=true &&
                    (item.startAt?.toLocalDate()==other.startAt?.toLocalDate() || item.startAt?.toLocalDate()==other.endAt?.toLocalDate()) &&
                    item.evidenceText.orEmpty().count { it in '가'..'힣' }<=3 -> true
                item.role==ScheduleRole.UNKNOWN && item.endAt!=null ->
                    item.startAt?.toLocalDate()==other.startAt?.toLocalDate() && item.endAt?.toLocalDate()==other.endAt?.toLocalDate()
                item.endAt==null && item.startAt==other.endAt ->
                    item.role==other.role || (item.role==ScheduleRole.UNKNOWN && Regex("까지|도착|인정|마감").containsMatchIn(item.evidenceText.orEmpty()))
                else -> false
            }
        }
    }.map { item ->
        if(events.any { other ->
            other.role==item.role && (other.title==item.title ||
                other.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) ||
                (other.role==ScheduleRole.EVENT && other.title in genericEventTitles)) && other.needsReview &&
                other.startAt==item.startAt && other.endAt==item.endAt
        })item.copy(needsReview=true) else item
    }.sortedByDescending { if(it.title in setOf("전분야접수","분야별접수"))1 else 0 }.distinctBy { item ->
        // 접수/제출 표기만 달라진 배너와 상세 표. 역할이 다른 일정은 남긴다.
        listOf(item.startAt,item.endAt,item.role,
            if(item.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION))null else item.title)
    }

    /** 하나의 일반 접수 배너를 빈틈 없이 나눈 두 분야별 접수 기간이 있으면 세부 쪽을 남긴다. */
    private fun coveredByNamedApplicationPeriods(item:ExtractedEvent,events:List<ExtractedEvent>):Boolean {
        if(item.role!=ScheduleRole.APPLICATION || item.timeSpecified==true || item.startAt==null || item.endAt==null ||
            item.title !in setOf("접수","접수 기간","접수기간"))return false
        val parts=events.filter { it!==item && it.role==item.role && it.startAt!=null && it.endAt!=null && it.timeSpecified!=true &&
            it.title in setOf("전분야접수","분야별접수") && it.startAt!!>=item.startAt!! && it.endAt!!<=item.endAt!! }
            .distinctBy { it.startAt to it.endAt }.sortedBy { it.startAt }
        return parts.size==2 && parts.map { it.title }.distinct().size==2 && parts.first().startAt==item.startAt &&
            parts.last().endAt==item.endAt && parts.first().endAt!!.toLocalDate().plusDays(1)==parts.last().startAt!!.toLocalDate()
    }
}
