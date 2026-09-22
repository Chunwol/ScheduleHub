package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*

/** 같은 모집의 서로 다른 마감은 버리지 않고 확인 대상으로 남긴다. 다른 차수/관람 대상은 비교하지 않는다. */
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
            // 날짜를 읽었더라도 접수인지 본행사인지 결정하지 못했다면 확정된 일정처럼 보이지 않는다.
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
            // 여러 가로 단계 뒤의 오른쪽 각주는 같은 '주요 일정' 구획 전체에 적용된다.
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
            // 표 앞의 변경 안내는 같은 '활동 일정' 구획 아래 단계에도 적용된다.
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
