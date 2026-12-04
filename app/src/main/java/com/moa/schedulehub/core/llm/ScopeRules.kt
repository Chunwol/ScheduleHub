package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole
import java.time.LocalDate
import java.time.LocalTime

internal object CalendarSourceScope {
    private val workEligibility=Regex("(?:촬영|제작)\\s*기간\\s*[:：].*(?:기간\\s*중|이후|이전|이내).*(?:사진|작품)")
    fun calendar(source:RecognizedText):RecognizedText = CommemorativeDateScope.apply(source.copy(lines=source.lines.filterNot { line ->
        workEligibility.containsMatchIn(line.text) || line.alternatives.any(workEligibility::containsMatchIn)
    }))
}

internal object CommemorativeDateScope {
    private val reference=Regex("(?:의\\s*날|기념일)\\s*([（(][^()（）]{2,24}[）)])")
    private val date=Regex("\\d{1,2}\\s*(?:월|[./])\\s*\\d{1,2}")
    private val connection=Regex("^\\s*(?:[과와]\\s*연계|[을를]\\s*중심으로|[을를]?\\s*기념)")
    private val creative=Regex("광고|포스터|작품|기사|콘텐츠|메시지|공모\\s*주제")
    private val attendance=Regex("개최|진행|모임|봉사활동|집결|관람|촬영")
    fun apply(source:RecognizedText):RecognizedText=source.copy(lines=source.lines.map { line ->
        val next=source.lines.filter { it!==line && line.width>0 && it.width>0 && it.top>=line.top+line.height*.7 &&
            it.top-line.top<=maxOf(it.height,line.height)*2 &&
            minOf(it.left+it.width,line.left+line.width)-maxOf(it.left,line.left)>=minOf(it.width,line.width)*.5 }
            .minByOrNull { it.top }?.text.orEmpty()
        val revised=strip(line.text,next)
        if(revised==line.text)line else line.copy(text=revised,alternatives=line.alternatives.map { strip(it,next) })
    })
    private fun strip(text:String,next:String):String {
        val removals=reference.findAll(text).mapNotNull { match ->
            val parenthesis=match.groups[1] ?: return@mapNotNull null
            val suffix=text.substring(match.range.last+1)
            if(!date.containsMatchIn(parenthesis.value) || !connection.containsMatchIn(suffix))return@mapNotNull null
            val context="$text $next"
            if(!creative.containsMatchIn(context))return@mapNotNull null
            val otherDates=date.containsMatchIn(suffix)
            if(attendance.containsMatchIn(context) && !otherDates)return@mapNotNull null
            parenthesis.range
        }.toList()
        var result=text
        removals.asReversed().forEach { result=result.removeRange(it) }
        return result
    }
}

internal object EventPlaceScope {
    private val commonLabel=Regex("^\\s*(?:장소|위치|venue|place)\\s*[:：]?\\s*(.+)$",RegexOption.IGNORE_CASE)
    private val onsite=setOf(ScheduleRole.EVENT,ScheduleRole.EDUCATION,ScheduleRole.INTERVIEW)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,overallPlace:String?):List<ExtractedEvent> {
        if(overallPlace.isNullOrBlank() || events.count { it.startAt!=null }<2)return events
        val normalize:(String)->String={ it.filterNot(Char::isWhitespace) }
        val shared=source.lines.mapNotNull { line -> commonLabel.matchEntire(line.text)?.groupValues?.get(1)?.trim() }
            .filter { it.isNotBlank() }.map(normalize).distinct().singleOrNull()
        val global=normalize(overallPlace)
        return events.map { event ->

            if(event.place?.let(normalize)!=global || normalize(event.evidenceText.orEmpty()).contains(global))event
            else if(shared==global && event.role in onsite)event
            else event.copy(place=null)
        }
    }
}

internal class ModelScheduleEvidence(source: RecognizedText, today: LocalDate) {
    private val scoped = CalendarSourceScope.calendar(source)
    private val reference = KoreanDateParser.referenceDate(scoped.text, today)
    private val programRows = ProgramTableRows.read(scoped,reference)
    private val units = ScheduleLayout.lines(scoped, reference).let { lines ->
        lines.flatMapIndexed { index, line ->
            val label = lines.getOrNull(index - 1)?.takeIf {
                key(it).length in 2..12 && KoreanDateParser.mentionedDates(it, reference).isEmpty()
            }
            ActivityExtractor.splitScheduleParts(line, reference).map { it to label }
        }
    }.filterNot { ScheduleSemantics.nonEvent(it.first) }
        .map { (text, label) -> UnitEvidence(text, KoreanDateParser.parseAll(text, reference), label) }

    data class Grounded(val proposed: ExtractedEvent, val event: ExtractedEvent, val genericBanner: Boolean, val structuredRow:Boolean=false)
    private data class UnitEvidence(val text: String, val dates: List<KoreanDateParser.Found>, val label: String? = null) {
        fun roleText(labelled: Boolean) = if (labelled) "$label $text" else text
    }

    fun find(proposed: ExtractedEvent): Grounded? {
        val title = key(proposed.title.orEmpty())
        if (!title.any(Char::isLetter) || title.replace(Regex("[0-9년월일시분초오전후요일]"), "").isBlank() || proposed.startAt == null) return null
        val matches = units.flatMap { unit ->
            val labelled = !key(unit.text).contains(title)
            if (labelled && (unit.label == null || key(unit.label) != title)) return@flatMap emptyList()
            unit.dates.filter { date -> matches(proposed, date, unit.text) && (!labelled || bareDate(unit.text, date)) }
                .map { Triple(unit, it, labelled) }
        }
        val withPlace = proposed.place?.takeIf(String::isNotBlank)?.let { place ->
            matches.filter { (unit, _, _) -> key(unit.text).contains(key(place)) }
        }.orEmpty()
        val matching = withPlace.ifEmpty { matches }

        if (matching.map { (unit, date, labelled) -> Triple(date.start, date.end, ScheduleSemantics.role(unit.roleText(labelled))) }.distinct().size != 1) return null
        if (matching.map { key(it.first.text) }.distinct().size != 1) return null
        val (unit, date, labelled) = matching.first()
        val text = unit.text
        val row=programRows.singleOrNull { it.unitText==text }
        val uncertainReading = scoped.lines.any { line -> line.requiresReview &&
            (key(text).contains(key(line.text)) || key(line.text).contains(key(text))) }
        return Grounded(proposed, proposed.copy(title=row?.title ?: proposed.title,startAt=date.start, endAt=date.end,
            role=ScheduleSemantics.role(unit.roleText(labelled)), timeSpecified=ActivityExtractor.hasTime(text), evidenceText=text,
            needsReview=proposed.needsReview || row?.needsReview==true || uncertainReading || ScheduleSemantics.unresolved(text) || PrintedWeekdayGuard.conflicts(text,reference),
            place=row?.place ?: proposed.place?.takeIf { key(text).contains(key(it)) }), isGenericBanner(text,date),row!=null)
    }

    private fun matches(event: ExtractedEvent, date: KoreanDateParser.Found, text: String): Boolean {
        val end = event.endAt
        if (date.start?.toLocalDate() != event.startAt?.toLocalDate()) return false
        if (end != null && end.toLocalDate() != (date.end ?: date.start)?.toLocalDate()) return false
        return if (ActivityExtractor.hasTime(text)) {
            event.startAt == date.start && (event.endAt == null || event.endAt == date.end)
        } else event.timeSpecified != true && event.startAt?.toLocalTime() in allDayTimes &&
            (end == null || end.toLocalTime() in allDayTimes)
    }

    private fun bareDate(text: String, date: KoreanDateParser.Found): Boolean {
        var rest = text
        date.matchedRanges.sortedByDescending { it.first }.forEach { rest = rest.removeRange(it) }
        return key(rest.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")).none(Char::isLetter)
    }

    private fun isGenericBanner(text: String, date: KoreanDateParser.Found): Boolean {
        var label = text
        date.matchedRanges.sortedByDescending { it.first }.forEach { label = label.removeRange(it) }
        label = label.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")
            .replace(Regex("(?:예정|변경\\s*가능|변동\\s*가능)"), "")

        return key(label) in setOf("행사", "일시", "일자", "대회기간", "행사기간", "행사당일")
    }

    companion object {
        private val allDayTimes = setOf(LocalTime.MIDNIGHT, LocalTime.of(23,59))
        fun key(text: String) = text.filter(Char::isLetterOrDigit)
        fun compatiblePlaces(a: ExtractedEvent, b: ExtractedEvent): Boolean {
            val first=key(a.place.orEmpty())
            val second=key(b.place.orEmpty())
            return first.isBlank() || second.isBlank() || first.contains(second) || second.contains(first)
        }
        fun sameMilestone(existing: ExtractedEvent, proposed: ExtractedEvent): Boolean {
            val evidence=key(existing.evidenceText.orEmpty())
            val sameEvidence=evidence.isNotBlank() && evidence==key(proposed.evidenceText.orEmpty())
            val title=key(existing.title.orEmpty())
            val sameTitle=title.isNotBlank() && title==key(proposed.title.orEmpty())

            val compared=if(sameEvidence && proposed.role==ScheduleRole.UNKNOWN)proposed.copy(role=existing.role)else proposed
            return sameWindow(existing,compared) && compatiblePlaces(existing,compared) &&
                (sameEvidence || sameTitle || qualifiedDivisionEcho(existing,compared))
        }

        fun qualifiedDivisionEcho(existing:ExtractedEvent,proposed:ExtractedEvent):Boolean {
            val phase=key(proposed.title.orEmpty()).removeSuffix("일자").removeSuffix("일")
            if(phase !in setOf("본선","결선","경연","행사","일정","일시","날짜") ||
                !key(existing.title.orEmpty()).matches(Regex(".{1,24}부문$phase")))return false
            val evidence=key(proposed.evidenceText.orEmpty())
            return evidence.isNotBlank() && existing.evidenceText.orEmpty().lineSequence().any { key(it)==evidence }
        }
        fun sameWindow(a: ExtractedEvent, b: ExtractedEvent): Boolean {
            if(a.startAt==null || b.startAt==null || a.role!=b.role)return false
            val timedA=a.timeSpecified ?: ActivityExtractor.hasTime(a.evidenceText.orEmpty())
            val timedB=b.timeSpecified ?: ActivityExtractor.hasTime(b.evidenceText.orEmpty())
            if(timedA!=timedB)return false

            return if(timedA)a.startAt==b.startAt && a.endAt==b.endAt
            else a.startAt?.toLocalDate()==b.startAt?.toLocalDate() &&
                (a.endAt ?: a.startAt)?.toLocalDate()==(b.endAt ?: b.startAt)?.toLocalDate()
        }
    }
}

internal object ScheduleConsistency {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,activityTitle:String):List<ExtractedEvent> {
        val applications=events.filter { it.role==ScheduleRole.APPLICATION && it.endAt!=null &&
            it.startAt?.toLocalDate()!=it.endAt?.toLocalDate() }
        val normalized=events.map { e ->
            val evidence=e.evidenceText.orEmpty().replace(Regex("\\s+"),"")
            if(e.role==ScheduleRole.UNKNOWN && e.startAt!=null && e.endAt==null && activityTitle.contains("공모전") &&
                Regex("^[~〜–—-]").containsMatchIn(evidence) && evidence.endsWith("까지"))
                e.copy(role=ScheduleRole.APPLICATION,title="접수마감")
            else if(e.role==ScheduleRole.EVENT && evidence.startsWith("진행기간") && source.text.contains("공모일정") &&
                e.endAt!=null && events.any { it.role==ScheduleRole.REVIEW && it.startAt?.isAfter(e.endAt)==true })
                e.copy(role=ScheduleRole.APPLICATION,title="진행기간")
            else if(e.role==ScheduleRole.UNKNOWN && e.startAt!=null && e.endAt!=null && activityTitle.contains("모집") &&
                applications.any { it.startAt?.toLocalDate()==e.startAt?.toLocalDate() } &&
                e.evidenceText.orEmpty().matches(Regex("[0-9./\\s()（）월화수목금토일년요일~〜–—-]+")))
                e.copy(role=ScheduleRole.APPLICATION,title="모집 기간")else e
        }
        fun scope(e:ExtractedEvent):String {
            if(e.title.orEmpty().replace(" ","").startsWith("질의접수"))return "질의"
            ScheduleSemantics.registrationTier(e.title.orEmpty())?.let { return "등록:$it" }
            if(e.title=="환불 신청")return "환불"
            val first=e.evidenceText.orEmpty().substringBefore('\n')
            if(e.evidenceText.orEmpty().contains('\n') && first==e.title && source.lines.any {
                    it.text==first || it.text.replace(Regex("^[①-⑳©ⓒ]\\s*"),"")==first })return first
            val text=e.evidenceText.orEmpty().replace(Regex("\\s+"),"")
            Regex("\\d+차|시즌\\d+|추가모집|일반관람|청년청중단|회원|비회원|[가-힣]+부문|[가-힣]+전형").find(text)?.let { return it.value }
            val anchor=source.lines.firstOrNull { it.text.length>=5 && e.evidenceText.orEmpty().contains(it.text) } ?: return ""
            if(anchor.width<=0)return ""
            return source.lines.filter { line -> line.top+line.height<=anchor.top && anchor.top-line.top<=anchor.height*4 &&
                line.left+line.width/2 in (anchor.left-anchor.height)..(anchor.left+anchor.width+anchor.height) &&
                Regex("관람|청중단|부문|전형").containsMatchIn(line.text) && Regex("모집|신청|접수").containsMatchIn(line.text) }
                .maxByOrNull { it.top }?.text?.replace(Regex("\\s+"),"").orEmpty()
        }
        val singleApplication=normalized.count { it.role==ScheduleRole.APPLICATION }==1
        val applicationPending=singleApplication && Regex("(?:세부)?모집일정(?:및신청방법)?(?:은|는)?추후(?:안내|공지)")
            .containsMatchIn(source.text.replace(Regex("\\s+"),""))
        val quotaDeadline=Regex("선착순\\s*(?:\\d+\\s*명\\s*(?:충족\\s*시\\s*)?|접수\\s*)?마감|정원\\s*마감\\s*시\\s*까지").containsMatchIn(source.text)
        return normalized.map { e ->
            val choice=educationChoice(source,e)
            if(choice!=null)return@map e.copy(needsReview=true,evidenceText=e.evidenceText.orEmpty()+"\n"+choice)
            val caveat=applicableCaveat(source,e)
            if(caveat!=null)return@map e.copy(needsReview=true,evidenceText=e.evidenceText.orEmpty()+"\n"+caveat)

            if(e.role==ScheduleRole.UNKNOWN && e.startAt!=null)return@map e.copy(needsReview=true)
            if(e.role!=ScheduleRole.APPLICATION || e.startAt==null)return@map e
            val last=e.endAt ?: e.startAt
            val conflict=normalized.any { other -> other!==e && other.role==e.role && other.startAt!=null &&
                (other.endAt ?: other.startAt)?.toLocalDate()!=last?.toLocalDate() && scope(e)==scope(other) &&
                ((e.endAt!=null && other.endAt!=null && e.startAt?.toLocalDate()==other.startAt?.toLocalDate()) ||
                    ((e.endAt?.toLocalDate()!=e.startAt?.toLocalDate() && Regex("마감").containsMatchIn(other.evidenceText.orEmpty())) ||
                        (other.endAt?.toLocalDate()!=other.startAt?.toLocalDate() && Regex("마감").containsMatchIn(e.evidenceText.orEmpty())))) }
            val earlyRegistration=ScheduleSemantics.registrationTier(e.title.orEmpty())!=null &&
                Regex("조기\\s*마감|선착순\\s*(?:접수\\s*)?마감").containsMatchIn(source.text)
            if(conflict || earlyRegistration || applicationPending || (singleApplication && quotaDeadline))e.copy(needsReview=true)else e
        }
    }

    private fun educationChoice(source:RecognizedText,event:ExtractedEvent):String? {
        if(event.role!=ScheduleRole.EDUCATION || event.startAt==null)return null
        val anchors=source.lines.filter { it.width>0 && event.evidenceText.orEmpty().contains(it.text) &&
            Regex("\\d{1,2}[./월]").containsMatchIn(it.text) }
        for(note in source.lines) {
            val reading=(listOf(note.text)+note.alternatives).firstOrNull {
                it.contains("교육") && Regex("중\\s*택\\s*[1일]").containsMatchIn(it)
            } ?: continue
            if(anchors.any { anchor -> anchor.top>=note.top && anchor.top-note.top<=maxOf(anchor.height,note.height)*5 &&
                minOf(anchor.left+anchor.width,note.left+note.width)-maxOf(anchor.left,note.left)>=minOf(anchor.width,note.width)*.5 })return reading
        }
        return null
    }

    private fun applicableCaveat(source:RecognizedText,event:ExtractedEvent):String? {
        if(event.startAt==null)return null
        val directAnchors=source.lines.filter { it.width>0 && it.text.length>=6 && event.evidenceText.orEmpty().contains(it.text) && Regex("\\d{1,2}[./월]").containsMatchIn(it.text) }
        val matchingAnchors=source.lines.filter { it.width>0 && it.text.length>=8 && (event.evidenceText.orEmpty().contains(it.text) ||
            ((ScheduleSemantics.role(it.text)==event.role || it.text.matches(Regex("[0-9\\s.~/()（）년월일화수목금토시분:–—-]+"))) && KoreanDateParser.parse(it.text,event.startAt!!.toLocalDate()).let { found ->
                found.start?.toLocalDate()==event.startAt!!.toLocalDate() && found.end?.toLocalDate()==event.endAt?.toLocalDate()
            })) &&
            Regex("\\d{1,2}[./월]").containsMatchIn(it.text) }
        return source.lines.firstOrNull { note ->
            val compact=note.text.replace(Regex("\\s+"),"")
            val noteBody=compact.trimStart('※','*','·','•','-')
            val changeNotice=Regex("^변동사항발생시.*(?:공지|별도안내)").containsMatchIn(noteBody)
            val anchors=if(changeNotice)matchingAnchors else directAnchors
            val global=changeNotice || Regex("^(?:상기일정|일정의경우|일정은|일정는|일정이|공모일정은).*(?:변동|변경).*(?:있음|있습니다|있어요|가능)").containsMatchIn(noteBody)

            val scheduleSection=if(global)source.lines.filter { label ->
                label.text.replace(Regex("[\\s|Iㅣ]"),"").matches(Regex("(?:주요|활동|교육|진행|행사|공모|대회)일정")) &&
                    label.top<note.top && note.top-label.top<=note.height*16 && note.left>=label.left-maxOf(note.height,label.height*2)
            }.maxByOrNull { it.top }else null
            if(scheduleSection!=null && anchors.any { anchor ->
                anchor.top>scheduleSection.top && anchor.top<note.top && anchor.left>=minOf(scheduleSection.left,note.left)-note.height &&
                    anchor.left+anchor.width<=note.left+note.width+note.height*4 &&
                    source.lines.none { boundary -> boundary.top>scheduleSection.top+scheduleSection.height && boundary.top<anchor.top &&
                        kotlin.math.abs(boundary.left-scheduleSection.left)<=note.height && boundary.height>=scheduleSection.height*.8 &&
                        Regex("내용|혜택|문의|방법|자격|대상").containsMatchIn(boundary.text) }
            })return@firstOrNull true
            if(changeNotice)return@firstOrNull false
            val selectable=event.role==ScheduleRole.EVENT && event.endAt!=null &&
                Regex("(?:희망)?날짜를선택|활동일선택가능").containsMatchIn(compact)

            val sectionHeading=if(global)source.lines.firstOrNull { label ->
                label.text.replace(Regex("\\s+"),"").matches(Regex("(?:활동|교육|진행|행사)일정")) &&
                    kotlin.math.abs(label.top-note.top)<=maxOf(label.height,note.height)*.6 &&
                    label.left+label.width<=note.left+note.height
            }else null
            val sectionBelow=sectionHeading!=null && anchors.any { anchor ->
                val center=anchor.left+anchor.width/2
                anchor.top>note.top && anchor.top-note.top<=note.height*12 &&
                    center in sectionHeading.left..(note.left+note.width+note.height*6) &&
                    source.lines.none { boundary -> boundary.top>note.top+note.height && boundary.top<anchor.top &&
                        kotlin.math.abs(boundary.left-sectionHeading.left)<=note.height &&
                        boundary.height>=note.height*1.2 && boundary.text.replace(" ","").length in 2..8 &&
                        Regex("내용|혜택|문의|방법|자격|대상").containsMatchIn(boundary.text) }
            }
            if(sectionBelow)return@firstOrNull true
            (global || selectable) && anchors.any { anchor ->
                val overlap=minOf(note.left+note.width,anchor.left+anchor.width)-maxOf(note.left,anchor.left)
                note.top>=anchor.top+anchor.height*.5 && note.top-anchor.top<=anchor.height*(if(global)20 else 4) &&
                    overlap>=minOf(note.width,anchor.width)*.5 &&
                    (global || source.lines.none { between -> between.top>anchor.top+anchor.height && between.top<note.top &&
                        between.left>=anchor.left-anchor.height && between.left<anchor.left+anchor.width &&
                        Regex("\\d{1,2}[./월]\\s*\\d{1,2}").containsMatchIn(between.text) })
            }
        }?.text
    }
}

internal object ScheduleDeduplicator {
    private val genericEventTitles = setOf("행사", "일시", "일자", "대회 기간", "행사기간", "행사 기간", "행사당일")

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

        !(item.role==ScheduleRole.ANNOUNCEMENT && item.title in setOf("결과 발표","결과발표") &&
            events.count { other -> other!==item && other.role==item.role && other.startAt==item.startAt && other.endAt==item.endAt &&
                other.timeSpecified==item.timeSpecified && other.title in setOf("온라인심사발표","최종심사발표") &&
                Regex("Online|Final",RegexOption.IGNORE_CASE).containsMatchIn(other.evidenceText.orEmpty()) }==1) &&

        !(item.role==ScheduleRole.UNKNOWN && item.timeSpecified!=true &&
            item.title.orEmpty().matches(Regex("[0-9\\s.()/~〜–—년월일-]+")) &&
            item.startAt?.toLocalDate()==item.endAt?.toLocalDate() && events.any { other ->
                other!==item && other.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) &&
                    other.endAt!=null && other.startAt?.toLocalDate()!=other.endAt?.toLocalDate() &&
                    other.endAt?.toLocalDate()==item.startAt?.toLocalDate() }) &&

        !(item.role==ScheduleRole.APPLICATION && Regex("수정(?:할\\s*수|\\s*가능)").containsMatchIn(item.evidenceText.orEmpty()) &&
            events.any { other -> other!==item && other.role==ScheduleRole.SUBMISSION && other.startAt==item.startAt &&
                other.endAt==item.endAt && other.timeSpecified==item.timeSpecified &&
                Regex("제출\\s*마감").containsMatchIn(other.evidenceText.orEmpty()) }) &&

        !(item.role==ScheduleRole.EVENT && item.timeSpecified!=true && item.endAt==null && item.title.orEmpty().contains("축제") &&
            events.count { other -> other!==item && other.role==ScheduleRole.EVENT && other.timeSpecified==true &&
                other.startAt?.toLocalDate()==item.startAt?.toLocalDate() && other.title=="행사 날짜" }==1) &&

        !(item.role==ScheduleRole.UNKNOWN && item.startAt!=null && item.endAt!=null && item.timeSpecified!=true &&
            events.any { it!==item && it.role==ScheduleRole.NOTICE && it.startAt==item.startAt && it.endAt==null } &&
            events.any { it!==item && it.role==ScheduleRole.SUBMISSION && it.endAt==item.endAt &&
                it.startAt?.isAfter(item.startAt)==true }) &&

        !(item.role==ScheduleRole.EVENT && item.title in setOf("예선","본선","최종결선") && events.any { other ->
            other!==item && other.role==ScheduleRole.APPLICATION && other.startAt==item.startAt &&
                other.endAt==item.endAt && other.timeSpecified==item.timeSpecified &&
                listOf("예선","본선","결선").any { phase -> item.evidenceText.orEmpty().contains(phase) &&
                    other.evidenceText.orEmpty().replace(" ","").contains("${phase}접수") } }) &&

        !(item.role==ScheduleRole.EVENT && item.title=="최종결선" &&
            item.evidenceText.orEmpty().replace(" ","").contains("결선발표") && events.count { other ->
                other!==item && other.role==item.role && other.startAt==item.startAt && other.endAt==item.endAt &&
                    other.timeSpecified==item.timeSpecified &&
                    Regex("최종PT(?:발표)?(?:및|[·/])시상",RegexOption.IGNORE_CASE).containsMatchIn(other.evidenceText.orEmpty().replace(" ","")) }==1) &&

        !(item.role in setOf(ScheduleRole.EVENT,ScheduleRole.EDUCATION) && item.timeSpecified!=true &&
            item.startAt!=null && item.endAt==null && !item.title.isNullOrBlank() &&
            events.count { other -> other!==item && other.role==item.role && other.title==item.title &&
                other.timeSpecified==true && other.startAt?.toLocalDate()==item.startAt?.toLocalDate() }==1) &&

        !(item.role==ScheduleRole.EVENT && item.endAt==null && item.timeSpecified!=true &&
            Regex("프로젝트").containsMatchIn(item.evidenceText.orEmpty()) && events.any { other ->
                other!==item && other.role==ScheduleRole.EVENT && other.endAt!=null &&
                    other.startAt==item.startAt && other.evidenceText.orEmpty().replace(" ","").contains("프로젝트기간") }) &&

        !(item.role==ScheduleRole.EVENT && item.timeSpecified!=true && item.startAt!=null &&
            (item.endAt==null || item.endAt?.toLocalDate()==item.startAt?.toLocalDate()) &&
            Regex("참석").containsMatchIn(item.evidenceText.orEmpty()) &&
            events.count { other -> other.role==ScheduleRole.EVENT && other.timeSpecified==true &&
                other.startAt?.toLocalDate()==item.startAt?.toLocalDate() }==1) &&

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

        !((item.role==ScheduleRole.UNKNOWN || (item.role==ScheduleRole.EVENT && item.title in genericEventTitles)) && item.endAt==null && item.timeSpecified!=true &&
            item.evidenceText.orEmpty().matches(Regex("[0-9./\\s()（）월화수목금토일년요일-]+")) && events.any { other ->
                other!==item && other.role==ScheduleRole.EVENT && other.endAt!=null &&
                    item.startAt?.toLocalDate() in listOf(other.startAt?.toLocalDate(),other.endAt?.toLocalDate()) }) &&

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

        listOf(item.startAt,item.endAt,item.role,
            if(item.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION))null else item.title)
    }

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
