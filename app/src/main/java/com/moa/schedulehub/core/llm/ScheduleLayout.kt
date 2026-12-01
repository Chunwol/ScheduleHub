package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.min
import kotlin.math.abs

/** 여러 열로 나뉜 일정표에서 줄바꿈된 기간과 바로 위 항목 이름을 같은 열끼리 연결한다. */
internal object ScheduleLayout {
    private val rangeEnd=Regex("[~〜–—-]\\s*$")
    fun lines(source: RecognizedText, today: LocalDate): List<String> {
        if(source.lines.none { it.width>0 })return plainLines(source,today)
        val programRows=ProgramTableRows.read(source,today)
        val readings=ClockFragmentJoiner.join(BilingualStageEvidence.apply(ModalityHeadings.apply(source,today),today).lines).map { line ->
            val compact=line.text.replace(Regex("\\s+"),"")
            val withArrow=(line.alternatives+listOfNotNull(line.numericReading)).filter { it.contains('→') &&
                it.replace(Regex("[\\s→]"),"")==compact && KoreanDateParser.mentionedDates(it,today).size==2 }
                .distinctBy { it.replace(Regex("\\s+"),"") }.singleOrNull()
            if(withArrow==null)line else line.copy(text=withArrow)
        }
        val linked=HorizontalPeriodFragments.join(readings,today).map { line -> if(hasCorroboratedArrow(line,readings,today) ||
            source.dateRangeLinks.any { it.startLeft==line.left && it.startTop==line.top } ||
            (!rangeEnd.containsMatchIn(line.text) && KoreanDateParser.mentionedDates(line.text,today).size==1 &&
                line.alternatives.any { alternative -> rangeEnd.containsMatchIn(alternative) &&
                    alternative.replace(rangeEnd,"").replace(Regex("\\s+"),"")==line.text.replace(Regex("\\s+"),"") }))
            line.copy(text=line.text+" ~")else line }
        val positioned=StackedScheduleLabels.annotate(StepTimelineLabels.annotate(joinLabelFragments(joinHorizontalRanges(joinDateFragments(linked),today,source.dateRangeLinks)),today),today).map { line ->
            val belowDates=source.lines.filter { it.top>line.top+line.height*.7 && it.top-line.top<=line.height*4 &&
                sameColumn(it,line) && KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }
            val inTable=belowDates.any { below -> source.lines.any { peer ->
                peer!==below && abs(peer.top-below.top)<maxOf(peer.height,below.height) &&
                    !sameColumn(peer,below) && KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() } }
            val besideTable=line.height in 1..20 && source.lines.any { date ->
                date.left>=line.left+line.width && date.left-line.left-line.width<line.height*6 &&
                    abs(date.top-line.top)<maxOf(date.height,line.height)*.6 &&
                    KoreanDateParser.mentionedDates(date.text,today).isNotEmpty() &&
                    source.lines.count { peer -> abs(peer.left-date.left)<date.height*2 &&
                        abs(peer.top-date.top)<date.height*6 && KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() }>=2 }
            val repaired=if((inTable || besideTable) && line.confidence in .01f.. .89f)
                ScheduleLabelNormalizer.repair(listOf(line.text)+line.alternatives) else null
            if(repaired!=null)return@map line.copy(text=repaired)
            if(KoreanDateParser.mentionedDates(line.text,today).isEmpty() && line.text.length<=10) {
                val supported=source.lines.filter { row -> row!==line && row.left>=line.left+line.width &&
                    row.left-line.left-line.width<=line.height*2 &&
                    abs(row.top+row.height/2-line.top-line.height/2)<=maxOf(row.height,line.height)*.6 &&
                    KoreanDateParser.mentionedDates(row.text,today).isNotEmpty() }
                    .flatMap { row -> row.alternatives.mapNotNull { reading ->
                        val begin=KoreanDateParser.parse(reading,today).matchedRanges.firstOrNull()?.first ?: return@mapNotNull null
                        ScheduleLabelNormalizer.corroborated(line.text,reading.take(begin).trim())
                    } }.distinct()
                if(supported.size==1)return@map line.copy(text=supported.single())
            }
            // 일반 영역에서는 다른 OCR이 실제 읽은 표제만 사용한다.
            val alternative=line.alternatives.filter { ScheduleSemantics.heading(it) && KoreanDateParser.mentionedDates(it,today).isEmpty() }.distinct()
            if(KoreanDateParser.mentionedDates(line.text,today).isEmpty() && ScheduleSemantics.role(line.text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN && alternative.size==1)
                line.copy(text=alternative.single()) else line
        }
        val education=Regex("교육|강좌|학습|양성\\s*과정").containsMatchIn(source.text)
        fun isHeading(line:TextLine)=ScheduleSemantics.heading(line.text) ||
            (education && line.text.trim().matches(Regex("\\d+차")))
        val consumed=mutableSetOf<Int>()
        return positioned.mapIndexedNotNull { index, line ->
            if(index in consumed)return@mapIndexedNotNull null
            programRows.singleOrNull { it.date.left==line.left && it.date.top==line.top && it.date.text==line.text }
                ?.let { return@mapIndexedNotNull it.unitText }
            val dates=KoreanDateParser.mentionedDates(line.text,today)
            if(dates.isEmpty())return@mapIndexedNotNull line.text
            // OCR 한쪽이 같은 행의 항목+날짜를 통째로 읽고 다른 쪽이 날짜를 또 읽은 경우.
            val parsed=KoreanDateParser.parse(line.text,today)
            if(ScheduleSemantics.role(line.text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN && positioned.any { peer ->
                peer!==line && peer.left<line.left && ScheduleSemantics.role(peer.text)!=com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN &&
                    abs(peer.top+peer.height/2-line.top-line.height/2)<maxOf(peer.height,line.height)*.5 &&
                    line.left-peer.left-peer.width<=line.height &&
                    KoreanDateParser.parse(peer.text,today).let { it.start==parsed.start && it.end==parsed.end }
            })return@mapIndexedNotNull null
            // OCR이 옆 칸의 날짜를 대상/참가비 본문으로 붙인 경우도 일정으로 만들지 않는다.
            val eligibilityHeading=positioned.filter { it.top+it.height<=line.top+2 &&
                line.top-it.top-it.height<=line.height*2 && sameColumn(it,line) }
                .maxByOrNull { it.top }?.takeIf { it.text.replace(" ","").matches(Regex("(?:참가|참여|지원|응모)대상|참가자격|응모자격|연령|나이|참가비용")) }
            if(eligibilityHeading!=null)return@mapIndexedNotNull "자격 기준 ${eligibilityHeading.text} ${line.text}"
            if(dates.size==1 && !ActivityExtractor.hasTime(line.text) && ScheduleSemantics.role(line.text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN) {
                var rest=line.text
                KoreanDateParser.parse(line.text,today).matchedRanges.sortedByDescending { it.first }.forEach { rest=rest.removeRange(it) }
                rest=rest.replace(Regex("(?i)MON|TUE|WED|THU|FRI|SAT|SUN|[월화수목금토일](?:요일)?"),"")
                    .replace(Regex("[\\s\\p{Punct}]"),"")
                if(rest.isEmpty() && positioned.any { other -> other!==line &&
                    abs(other.top+other.height/2-line.top-line.height/2)<=maxOf(other.height,line.height)*.7 &&
                    maxOf(line.left,other.left)-minOf(line.left+line.width,other.left+other.width)<=line.height &&
                    KoreanDateParser.mentionedDates(other.text,today).let { it.size==2 && it.containsAll(dates) } &&
                    KoreanDateParser.parse(other.text,today).end!=null })return@mapIndexedNotNull null
            }
            var text=line.text
            var lastDateLine=line
            if(ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.NOTICE) {
                // 일정표 한 칸에 '공고 및 / 신청서접수'가 줄바꿈된 경우 둘은 같은 접수 단계다.
                val below=positioned.filter { it!==line && it.top>=line.top+line.height*.7 &&
                    it.top-line.top<=line.height*4 && sameColumn(it,line) &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() }.sortedBy { it.top }.take(2)
                if(below.size==2 && below.first().text.replace(" ","")=="공고및" &&
                    ScheduleSemantics.role(below.last().text)==com.moa.schedulehub.core.model.ScheduleRole.APPLICATION)
                    text="공고 및 ${below.last().text} $text"
            }
            if(!text.trimStart().startsWith("(")) {
                val next=positioned.withIndex().filter { it.index!=index && it.index !in consumed &&
                    (it.value.top>=line.top+line.height*.7 || overlappingRangeContinuation(line,it.value,today)) &&
                    it.value.top<=line.top+line.height*4 &&
                    (sameColumn(line,it.value) || (dates.size==1 && Regex("^\\s*[~〜–—-]").containsMatchIn(it.value.text) &&
                        min(line.left+line.width,it.value.left+it.value.width)-maxOf(line.left,it.value.left)>=min(line.width,it.value.width)*.5)) &&
                    // 한쪽 끝이 열린 기간만 잇는다. 다음 행이 이미 완성된 기간이면 별도 일정이다.
                    // '발대식 10/5 13:00~' 뒤의 '운영 9/28~11/13'을 합치지 않는다.
                    dates.size==1 && (KoreanDateParser.mentionedDates(it.value.text,today).size==1 ||
                        shortRangeContinuation(line,it.value,positioned,today)) &&
                    (rangeEnd.containsMatchIn(text) || (dates.size==1 && !text.contains("까지") && !Regex("^\\s*[~〜–—-]").containsMatchIn(text) && Regex("^\\s*[~〜–—-]").containsMatchIn(it.value.text))) }
                    .minByOrNull { it.value.top }
                if(next!=null) {
                    // 줄바꿈한 기간은 첫 날짜 옆의 시작 시각도 자기 날짜에 남긴다.
                    val startTime=positioned.withIndex().filter { it.index !in consumed && it.index!=index && it.index!=next.index &&
                        !ActivityExtractor.hasTime(text) && standaloneTime(it.value.text) &&
                        it.value.left>=line.left+line.width-minOf(it.value.height,line.height)*.6 && it.value.left-line.left-line.width<=line.height*2 &&
                        abs(it.value.top+it.value.height/2-line.top-line.height/2)<=maxOf(it.value.height,line.height)*.6 }
                        .minByOrNull { it.value.left }
                    if(startTime!=null) {
                        text=if(rangeEnd.containsMatchIn(text))text.replace(rangeEnd," ${startTime.value.text} ~")else text+" "+startTime.value.text
                        consumed+=startTime.index
                    }
                    text+=" "+next.value.text;lastDateLine=next.value;consumed+=next.index
                }
            }
            val prefix=text.take(KoreanDateParser.parse(text,today).matchedRanges.firstOrNull()?.first ?: text.length)
            if(ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN ||
                ((ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.EVENT ||
                    (ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.NOTICE && prefix.none(Char::isLetter))) &&
                    ScheduleSemantics.role(prefix)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN &&
                    !(ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.EVENT &&
                        ScheduleSemantics.heading(NamedScheduleTimes.phase(text,today)) &&
                        !NamedScheduleTimes.phase(text,today).matches(Regex("[()（）\\s]*\\d+박\\s*\\d+일[()（）\\s]*"))))) {
                val leftHeadings=positioned.filter { isHeading(it) &&
                    !ScheduleLabelOwnership.blockedAbove(it,line,positioned,today) &&
                    !ScheduleLabelOwnership.belongsToLeftColumn(it,line,positioned,today) &&
                    !(it.text.replace(" ","")=="공고일" && Regex("^\\s*[~〜–—-]").containsMatchIn(text)) &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                    it.top<=line.top+line.height*1.1 && line.top-it.top<=line.height*2.5 &&
                    it.left+it.width<=line.left+minOf(it.height,line.height)*.6 && (line.left-(it.left+it.width)<=line.height*8 ||
                        abs((it.top+it.height/2)-(line.top+line.height/2))<=maxOf(it.height,line.height)*.6) }
                val sideHeading=leftHeadings.filter { abs((it.top+it.height/2)-(line.top+line.height/2))<=maxOf(it.height,line.height)*.95 }
                    .minByOrNull { abs((it.top+it.height/2)-(line.top+line.height/2))*4+line.left-it.left-it.width }
                val rightHeading=positioned.filter { it!==line && isHeading(it) &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                    it.left>=line.left+line.width-line.height*.15 && it.left-line.left-line.width<=line.height*8 &&
                    abs(it.top+it.height/2-line.top-line.height/2)<=minOf(it.height,line.height)*.6 &&
                    // 오른쪽 표제에 이미 그 오른쪽 날짜가 있으면 왼쪽 큰 배너의 표제로 빼앗지 않는다.
                    positioned.none { peer -> peer!==line && peer.left>=it.left+it.width &&
                        peer.left-it.left-it.width<=it.height*10 &&
                        abs(peer.top+peer.height/2-it.top-it.height/2)<=maxOf(peer.height,it.height)*.7 &&
                        KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() } }
                    .minByOrNull { it.left }
                val aboveHeadings=positioned.filter { isHeading(it) &&
                    !ScheduleLabelOwnership.blockedAbove(it,line,positioned,today) &&
                    it.height in (line.height*.4).toInt()..(line.height*
                        (if(it.text.replace(" ","").matches(Regex("(?:서포터즈|참가자|활동가|봉사자)모집")))3 else 2)).toInt() &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                    it.top<line.top && it.top+it.height<=line.top+line.height*.35 && line.top-(it.top+it.height)<=line.height*7 &&
                    (sameColumn(it,line) || (line.top-it.top-it.height<=line.height &&
                        minOf(it.left+it.width,line.left+line.width)-maxOf(it.left,line.left)>=minOf(it.width,line.width)*.5) ||
                        (it.left<line.left && line.left-it.left-it.width in (-line.height*.6).toInt()..line.height && line.top-it.top-it.height<line.height*2) ||
                        (Regex("^DAY\\s*\\d+",RegexOption.IGNORE_CASE).containsMatchIn(it.text) && abs(line.left-it.left)<line.height*2)) }
                // 바로 위 칸의 표제를 먼저 찾는다. 옆 칸의 낮은 표제가 조금 더 가깝다고 넘어가지 않는다.
                val closeAbove=aboveHeadings.filter { line.top-it.top-it.height<=line.height &&
                    minOf(it.left+it.width,line.left+line.width)-maxOf(it.left,line.left)>=minOf(it.width,line.width)*.5 }
                val aboveHeading=closeAbove.ifEmpty { aboveHeadings.filter { sameColumn(it,line) }.ifEmpty { aboveHeadings } }.maxByOrNull { it.top }
                val unknownHeader=positioned.any { it.top+it.height<=line.top+2 && line.top-it.top-it.height<=line.height*2 &&
                    sameColumn(it,line) && it.text.any(Char::isLetter) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                // 가로 단계표에서는 날짜 아래에 표제를 쓰기도 한다. 여러 열의 반복 배치가 있어야 넓힌다.
                val timeline=positioned.count { peer ->
                    abs(peer.top-line.top)<=maxOf(peer.height,line.height)*.65 &&
                        KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() && positioned.any { label ->
                            isHeading(label) && (sameColumn(label,peer) ||
                                (abs(label.left-peer.left)<=peer.height*2.5 &&
                                    minOf(label.left+label.width,peer.left+peer.width)-maxOf(label.left,peer.left)>=minOf(label.width,peer.width)*.3)) && label.top>=peer.top+peer.height*.7 &&
                                label.top-peer.top<=peer.height*4 }
                }>=3
                val belowHeading=positioned.filter { isHeading(it) && it.top>=line.top+line.height*.7 &&
                    it.height>=line.height*.5 &&
                    it.top-line.top<=line.height*(if(timeline)4 else 2) && (sameColumn(it,line) ||
                        (timeline && abs(it.left-line.left)<=line.height*2.5 &&
                            minOf(it.left+it.width,line.left+line.width)-maxOf(it.left,line.left)>=minOf(it.width,line.width)*.3 &&
                            positioned.none { peer -> peer!==line && abs(peer.top-line.top)<=line.height &&
                                KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() &&
                                abs(peer.left+peer.width/2.0-it.left-it.width/2.0)<abs(line.left+line.width/2.0-it.left-it.width/2.0) })) &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                    .minByOrNull { it.top }
                fun distance(h:TextLine):Double {
                    val dx=maxOf(0,maxOf(h.left,line.left)-minOf(h.left+h.width,line.left+line.width))
                    val dy=abs(h.top+h.height/2.0-line.top-line.height/2.0)
                    return dx+dy*4.0
                }
                val rightColumn=rightHeading?.takeIf { h -> positioned.count { peer ->
                    peer!==line && sameColumn(peer,line) &&
                        abs(peer.left+peer.width/2.0-line.left-line.width/2.0)<=maxOf(peer.height,line.height)*1.5 &&
                        abs(peer.top-line.top)<=line.height*10 &&
                        KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() && positioned.any { label ->
                            isHeading(label) && sameColumn(label,h) &&
                                abs(label.top+label.height/2-peer.top-peer.height/2)<=minOf(label.height,peer.height)*.6 }
                }>=1 }
                val broadAbove=aboveHeading!=null && positioned.count { peer ->
                    abs(peer.top-line.top)<=maxOf(peer.height,line.height)*.65 && sameColumn(peer,aboveHeading) &&
                        KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() }>=2
                // 같은 열 위쪽의 표제가 있으면 멀리 떨어진 옆 단락을 같은 행 제목으로 삼지 않는다.
                val localRight=rightHeading?.takeUnless { rightColumn==null && aboveHeading!=null &&
                    sameColumn(aboveHeading,line) && it.left-line.left-line.width>line.height*2 }
                // 제목-날짜-설명의 세 줄 카드에서 아래 설명이 더 가까워도 제목을 바꾸지 않는다.
                val cardHeading=aboveHeading?.takeIf { !timeline && !broadAbove && rightColumn==null &&
                    line.top-it.top-it.height<=line.height*.6 && sameColumn(it,line) &&
                    abs(it.left-line.left)<=line.height && it.text.replace(" ","").length<=16 }
                val sectionHeading=aboveHeading?.takeIf { !timeline && !broadAbove && rightColumn==null &&
                    ScheduleLabelOwnership.ownsNearbySection(it,line,sideHeading,localRight,positioned) }
                // 작은 날짜 카드 옆의 대형 모집 문구는 카드 자체의 표제보다 우선하지 않는다.
                val localCard=cardHeading?.takeIf { h -> localRight==null && (sideHeading==null ||
                    (sideHeading.height>line.height*1.5 && sideHeading.width>line.width*1.5 &&
                        h.height<=line.height*1.25 &&
                        abs(h.left+h.width/2.0-line.left-line.width/2.0)<=line.height*.75)) }
                val geometricHeading=if(timeline && belowHeading!=null && ((aboveHeading==null && !unknownHeader) || broadAbove))belowHeading else if(rightColumn!=null)rightColumn else if(sideHeading?.text?.trim() in setOf("활동","행사") && aboveHeading!=null)aboveHeading else
                    sectionHeading ?: localCard ?: listOfNotNull(sideHeading,localRight,aboveHeading,belowHeading?.takeIf { it.top-line.top<=line.height*2 }).minByOrNull(::distance) ?:
                    if(unknownHeader)null else leftHeadings.filter { h -> positioned.none { other ->
                        other!==line && KoreanDateParser.mentionedDates(other.text,today).isNotEmpty() &&
                            abs(other.top+other.height/2-line.top-line.height/2)<maxOf(other.height,line.height) &&
                            other.left+other.width>h.left && other.left+other.width/2<line.left+line.width/2
                    } }.minByOrNull { abs(it.top-line.top)*2+line.left-it.left-it.width }
                val heading=linkedLabel(source,line,positioned,today) ?: geometricHeading
                if(heading!=null) {
                    val round=positioned.filter { it!==heading && it.text.trim().matches(Regex("\\d+차")) &&
                        sameColumn(it,heading) && it.top+it.height<=heading.top+heading.height*.3 &&
                        heading.top-it.top-it.height<=heading.height*.7 &&
                        !Regex("\\d+차").containsMatchIn(heading.text) }.singleOrNull()
                    // '본선 / 현장심사'처럼 두 줄로 쓴 같은 표제 셀만 이어 붙인다.
                    val continuation=positioned.filter { it!==heading && it!==line &&
                        heading.text.trim() in setOf("예선","본선","결선") &&
                        ScheduleSemantics.role(it.text)==com.moa.schedulehub.core.model.ScheduleRole.REVIEW &&
                        it.left+it.width<=line.left+line.height*.6 && sameColumn(it,heading) &&
                        it.top>=heading.top+heading.height*.65 && it.top-heading.top-heading.height<=line.height*.75 &&
                        abs(it.top+it.height/2-line.top-line.height/2)<=line.height*1.5 &&
                        isHeading(it) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                        .minByOrNull { it.top }
                    text=listOfNotNull(round?.text,heading.text,continuation?.text).joinToString(" ")+
                        (if(education && heading.text.trim().matches(Regex("\\d+차|운영")))" 교육 "else " ")+text
                    // 뒤에 별도의 결과 발표가 있는 공모전의 본선 발표는 심사 발표다.
                    if(heading.text.replace(" ","")=="본선발표" && source.text.replace(" ","").contains("결과발표"))
                        text=text.replaceFirst(heading.text,"본선 발표심사")
                }
            }
            if(KoreanDateParser.mentionedDates(text,today).size==1) {
                val time=positioned.withIndex().filter { it.index !in consumed && it.value.top>=line.top+line.height*.7 &&
                    it.value.top<=line.top+line.height*3 && (sameColumn(line,it.value) ||
                        (it.value.top-line.top-line.height<=line.height &&
                            min(line.left+line.width,it.value.left+it.value.width)-maxOf(line.left,it.value.left)>=min(line.width,it.value.width)*.5)) &&
                    KoreanDateParser.mentionedDates(it.value.text,today).isEmpty() && timeLine(it.value.text) &&
                    positioned.none { between -> between.top > line.top + line.height * .7 &&
                        between.top < it.value.top && sameColumn(line,between) &&
                        KoreanDateParser.mentionedDates(between.text,today).isNotEmpty() } }
                    .minByOrNull { it.value.top }
                if(time!=null) { text+=" "+time.value.text; consumed+=time.index }
                else if(!ActivityExtractor.hasTime(text)) {
                    // 날짜 오른쪽의 큰 시각 박스(예: 모집 마감 23:59).
                    val sideTime=positioned.withIndex().filter { it.index !in consumed && it.index!=index &&
                        standaloneTime(it.value.text) && KoreanDateParser.mentionedDates(it.value.text,today).isEmpty() &&
                        it.value.left>=line.left+line.width-minOf(it.value.height,line.height)*.6 && it.value.left-line.left-line.width<=line.height*2 &&
                        abs(it.value.top+it.value.height/2-line.top-line.height/2)<=maxOf(it.value.height,line.height)*.6 }
                        .minByOrNull { it.value.left }
                    if(sideTime!=null) { text+=" "+sideTime.value.text;consumed+=sideTime.index }
                }
            }
            else if(!ActivityExtractor.hasTime(text.substring((KoreanDateParser.parse(text,today).matchedRanges.lastOrNull()?.last ?: -1)+1))) {
                // 기간 끝 바로 아래의 24시/18시처럼 줄바꿈한 마감. 다른 기간 행을 건너지 않는다.
                val belowTime=positioned.withIndex().filter { it.index !in consumed && it.index!=index &&
                    timeLine(it.value.text) && !it.value.text.contains("매주") &&
                    KoreanDateParser.mentionedDates(it.value.text,today).isEmpty() &&
                    it.value.top>=lastDateLine.top+lastDateLine.height*.7 && it.value.top-lastDateLine.top-lastDateLine.height<=lastDateLine.height &&
                    sameColumn(it.value,lastDateLine) && positioned.none { between -> between!==lastDateLine && between!==it.value &&
                        between.top>lastDateLine.top+lastDateLine.height*.7 && between.top<it.value.top && sameColumn(between,lastDateLine) &&
                        KoreanDateParser.mentionedDates(between.text,today).isNotEmpty() } }.minByOrNull { it.value.top }
                val sideTime=positioned.withIndex().filter { it.index !in consumed && it.index!=index &&
                    standaloneTime(it.value.text) && KoreanDateParser.mentionedDates(it.value.text,today).isEmpty() &&
                    it.value.left>=lastDateLine.left+lastDateLine.width-minOf(it.value.height,lastDateLine.height)*.6 && it.value.left-lastDateLine.left-lastDateLine.width<=lastDateLine.height*2 &&
                    abs(it.value.top+it.value.height/2-lastDateLine.top-lastDateLine.height/2)<=maxOf(it.value.height,lastDateLine.height)*.6 }
                    .minByOrNull { it.value.left }
                if(sideTime!=null) { text+=" "+sideTime.value.text;consumed+=sideTime.index }
                else if(belowTime!=null) { text+=" "+belowTime.value.text;consumed+=belowTime.index }
            }
            // 세부 심사 설명 바로 아래 '일시'는 앞의 심사 단계에 속한다.
            if(prefix.trim(' ','※','·',':','：').matches(Regex("일[시자]\\d*"))) {
                val stage=positioned.filter { it.top+it.height<=line.top+2 && line.top-it.top-it.height<=line.height*3 && sameColumn(it,line) &&
                    KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                    .maxByOrNull { it.top }?.text?.let { Regex("^[·•\\s]*((?:\\d+차)?(?:서면|발표)?심사|면접(?:일정)?)").find(it)?.groupValues?.get(1) }
                if(stage!=null)text="$stage $text"
            }
            // 바로 아래 같은 열의 '일정 조율 후'는 해당 기간에만 적용한다. 일반 변경 가능 안내와 구분한다.
            val caveat=positioned.filter { it!==line && it.top>=line.top+line.height*.7 &&
                it.top-line.top<=line.height*3.5 && sameColumn(it,line) &&
                (Regex("일정\\s*조율\\s*후").containsMatchIn(it.text) ||
                    (ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.APPLICATION &&
                        Regex("조기\\s*마감|충원\\s*시.*모집").containsMatchIn(it.text)) ||
                    (ScheduleSemantics.role(text)==com.moa.schedulehub.core.model.ScheduleRole.INTERVIEW &&
                        Regex("면접\\s*시간.*추후\\s*공지").containsMatchIn(it.text))) &&
                KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                positioned.none { between -> between!==line && between.top>line.top+line.height*.7 &&
                    between.top<it.top && sameColumn(between,line) && KoreanDateParser.mentionedDates(between.text,today).isNotEmpty() }
            }.minByOrNull { it.top }
            if(caveat!=null)text+=" "+caveat.text
            if(KoreanDateParser.parse(text,today).end!=null && positioned.any { it.top>line.top &&
                it.top-line.top<line.height*5 && sameColumn(it,line) && Regex("활동일\\s*선택\\s*가능").containsMatchIn(it.text) })
                text+=" 활동일 선택 가능"
            text
        }
    }
    /** 전체 행 OCR에만 남은 화살표는 양옆 날짜가 각각 확인될 때만 사용한다. */
    private fun hasCorroboratedArrow(line:TextLine,lines:List<TextLine>,today:LocalDate):Boolean {
        if(line.requiresReview || KoreanDateParser.mentionedDates(line.text,today).size!=1)return false
        val first=KoreanDateParser.mentionedDates(line.text,today).single()
        return line.alternatives.any { reading ->
            val arrow=Regex("[→⇒▶>]").find(reading) ?: return@any false
            val before=reading.take(arrow.range.first)
            val after=reading.substring(arrow.range.last+1)
            val left=KoreanDateParser.parse(before,today)
            val right=KoreanDateParser.parse(after,today)
            if(left.start?.toLocalDate()!=first || left.matchedRanges.size!=1 || right.matchedRanges.size!=1 ||
                !before.substring(left.matchedRanges.single().last+1).matches(Regex("[\\s.()（）\\[\\]월화수목금토일요일]*")) ||
                after.take(right.matchedRanges.single().first).isNotBlank())return@any false
            lines.count { peer -> peer!==line && !peer.requiresReview &&
                peer.left>=line.left+line.width-line.height*.15 && peer.left-line.left-line.width<=line.height*2 &&
                abs(peer.top+peer.height/2.0-line.top-line.height/2.0)<=maxOf(peer.height,line.height)*.6 &&
                KoreanDateParser.mentionedDates(peer.text,today)==setOf(right.start?.toLocalDate()) }==1
        }
    }
    /** 기울어진 글자의 OCR 박스는 다음 줄과 겹칠 수 있다. 선행 '~'와 정렬이 명확한 두 줄만 잇는다. */
    private fun overlappingRangeContinuation(start:TextLine,end:TextLine,today:LocalDate):Boolean {
        if(start.height<=0 || end.height<=0 || start.width<=0 || end.width<=0 ||
            !Regex("^[ \\t]*[~〜–—-]").containsMatchIn(end.text))return false
        val overlap=minOf(start.left+start.width,end.left+end.width)-maxOf(start.left,end.left)
        val centerGap=end.top+end.height/2.0-start.top-start.height/2.0
        if(overlap<minOf(start.width,end.width)*.8 || centerGap<minOf(start.height,end.height)*.5 ||
            end.top<=start.top || end.top+end.height<=start.top+start.height)return false
        val first=KoreanDateParser.mentionedDates(start.text,today).singleOrNull() ?: return false
        val last=KoreanDateParser.mentionedDates(end.text,today).singleOrNull() ?: return false
        return !last.isBefore(first)
    }

    /** 같은 칸의 다음 줄 '~28.(화)'는 바로 위 날짜의 월만 상속한다. 인원·시각은 제외한다. */
    private fun shortRangeContinuation(start:TextLine,end:TextLine,lines:List<TextLine>,today:LocalDate):Boolean {
        if(end.top-start.top-start.height>maxOf(start.height,end.height) ||
            !end.text.trim().matches(Regex("""[~〜–—-]\s*\d{1,2}\s*(?:일|\.?\s*[（(\[][월화수목금토일](?:요일)?[）)\]])(?:\s*(?:오전|오후)?\s*\d{1,2}(?::\d{2}|시(?:\s*\d{1,2}분)?)\s*(?:까지|마감)?)?""")))return false
        if(lines.any { it!==start && it!==end && it.top>start.top+start.height*.5 &&
                it.top<end.top && sameColumn(it,start) && it.text.any(Char::isLetterOrDigit) })return false
        val combined=KoreanDateParser.parse(start.text+" "+end.text,today)
        return combined.matchedRanges.size==2 && combined.start!=null && combined.end!=null &&
            !combined.end.isBefore(combined.start)
    }

    private fun joinHorizontalRanges(lines:List<TextLine>,today:LocalDate,links:List<com.moa.schedulehub.core.model.DateRangeLink>):List<TextLine> {
        val pairs=lines.mapNotNull { left ->
            if(KoreanDateParser.mentionedDates(left.text,today).size!=1 || !rangeEnd.containsMatchIn(left.text))return@mapNotNull null
            if(lines.any { it!==left && it.top>=left.top+left.height*.7 && it.top<=left.top+left.height*4 &&
                sameColumn(left,it) && KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() })return@mapNotNull null
            val right=lines.filter { it!==left && it.left>left.left+left.width &&
                (it.left-left.left-left.width<=maxOf(it.height,left.height)*6 || links.any { link ->
                    link.startLeft==left.left && link.startTop==left.top && link.endLeft==it.left && link.endTop==it.top }) &&
                abs(it.top+it.height/2-left.top-left.height/2)<=maxOf(it.height,left.height)*.6 &&
                ScheduleSemantics.role(it.text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN &&
                !rangeEnd.containsMatchIn(it.text) &&
                KoreanDateParser.mentionedDates(it.text,today).size==1 }.minByOrNull { it.left }
            if(right==null)null else left to right
        }.toMap()
        return lines.filterNot { it in pairs.values }.map { line ->
            val right=pairs[line]
            if(right==null)line else line.copy(text=line.text+" "+right.text,width=right.left+right.width-line.left,
                requiresReview=line.requiresReview || right.requiresReview)
        }
    }
    private fun joinDateFragments(lines:List<TextLine>):List<TextLine> {
        val consumed=mutableSetOf<TextLine>()
        val joined=lines.map { line ->
            if(!Regex("^\\.?\\d{1,2}[./]\\d{1,2}").containsMatchIn(line.text))return@map line
            val year=lines.firstOrNull { it.text.trim().matches(Regex("20\\d{2}\\.")) &&
                it.left<line.left && abs(it.top+it.height/2-line.top-line.height/2)<maxOf(it.height,line.height)*.7 &&
                abs(it.left+it.width-line.left)<line.height }
            if(year==null)line else { consumed+=year;line.copy(text=year.text.trim()+line.text.trimStart('.'),left=year.left,width=line.left+line.width-year.left) }
        }
        return joined.filterNot { it in consumed }
    }
    private fun joinLabelFragments(lines: List<TextLine>): List<TextLine> {
        val consumed=mutableSetOf<Int>()
        return lines.mapIndexedNotNull { index,line ->
            if(index in consumed)return@mapIndexedNotNull null
            val stage=line.text.trim()
            if(stage.replace(" ","").matches(Regex("서류|면접|최종|예선|본선|OT|(?:예선|본선|최종)(?:진출|선정)(?:팀|자)"))) {
                val next=lines.withIndex().singleOrNull { it.index !in consumed && it.index!=index &&
                    sameColumn(it.value,line) && it.value.top>=line.top+line.height*.65 &&
                    it.value.top-line.top-line.height<=line.height*.5 &&
                    (it.value.text.replace(" ","").matches(Regex("합격자?발표|결과발표")) ||
                        (Regex("(?:진출|선정)(?:팀|자)$").containsMatchIn(stage) && it.value.text.trim()=="발표") ||
                        (stage=="OT" && it.value.text.replace(" ","")=="및MT")) }
                if(next!=null) {
                    consumed+=next.index
                    val left=minOf(line.left,next.value.left)
                    return@mapIndexedNotNull next.value.copy(text=stage+" "+next.value.text,left=left,
                        width=maxOf(line.left+line.width,next.value.left+next.value.width)-left)
                }
            }
            if(line.text.replace(Regex("[•·\\s]"),"")=="수료증및") {
                val next=lines.withIndex().singleOrNull { it.index !in consumed && it.index!=index &&
                    it.value.text.replace(" ","")=="혜택지급" && sameColumn(it.value,line) &&
                    it.value.top>=line.top+line.height*.7 && it.value.top-line.top<=line.height*1.5 }
                if(next!=null) {
                    consumed+=next.index
                    return@mapIndexedNotNull line.copy(text="수료증 및 혜택 지급")
                }
            }
            if(!line.text.trim().matches(Regex("[가-힣]")))return@mapIndexedNotNull line
            val next=lines.withIndex().firstOrNull { it.index !in consumed && it.index!=index &&
                it.value.text.trim().matches(Regex("[가-힣]")) &&
                abs(it.value.top-line.top)<maxOf(line.height,it.value.height)*.4 &&
                it.value.left>=line.left+line.width-2 && it.value.left-line.left-line.width<line.height*1.5 }
            val combined=line.text.trim()+next?.value?.text?.trim().orEmpty()
            if(next!=null && combined in setOf("일시","일자","접수","심사","발표","모집","시상")) {
                consumed+=next.index
                line.copy(text=combined,width=next.value.left+next.value.width-line.left)
            } else line
        }
    }
    private fun timeLine(text: String): Boolean = ActivityExtractor.hasTime(text) &&
        Regex("^(?:[•·:：]\\s*)?(?:(?:활동\\s*)?시간|한국\\s*시간|KST|TIME\\s*:|자정|(?:[월화수목금토일]요일\\s*)?(?:오전|오후|아침|저녁)?\\s*\\d{1,2}\\s*(?:시|:|[~–-]\\s*\\d))",RegexOption.IGNORE_CASE).containsMatchIn(text.trim()) &&
        !Regex("문의|업무|상담|운영\\s*시간").containsMatchIn(text)

    /** 날짜 옆 시각 박스에는 옆 열의 프로그램 제목이 들어오면 안 된다. */
    private fun standaloneTime(text:String):Boolean {
        if(!ActivityExtractor.hasTime(text))return false
        val rest=text.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]|오전|오후|아침|저녁|자정|까지|마감|부터|시간|[AP]M|KST",RegexOption.IGNORE_CASE),"")
            .replace(Regex("[0-9\\s:시분~〜–—.()（）-]"),"")
        return rest.isEmpty()
    }

    private fun plainLines(source: RecognizedText,today: LocalDate): List<String> {
        val lines=source.lines.map { it.text }.toMutableList()
        val consumed=mutableSetOf<Int>()
        return lines.mapIndexedNotNull { index,text ->
            if(index in consumed)return@mapIndexedNotNull null
            val next=lines.getOrNull(index+1)
            if(KoreanDateParser.mentionedDates(text,today).isNotEmpty() && !ActivityExtractor.hasTime(text) &&
                next!=null && timeLine(next) && KoreanDateParser.mentionedDates(next,today).isEmpty()) {
                consumed+=index+1
                "$text $next"
            } else text
        }
    }
    private fun sameColumn(a: TextLine,b: TextLine): Boolean {
        if(a.width<=0 || b.width<=0)return false
        val intersection=min(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)
        return intersection>=min(a.width,b.width)*.7
    }

    private fun linkedLabel(source:RecognizedText,date:TextLine,positioned:List<TextLine>,today:LocalDate):TextLine? {
        val link=source.scheduleLabelLinks.filter { it.dateLeft==date.left && it.dateTop==date.top }.distinct().singleOrNull() ?: return null
        val rawDate=source.lines.singleOrNull { it.left==link.dateLeft && it.top==link.dateTop } ?: return null
        val rawLabel=source.lines.singleOrNull { it.left==link.labelLeft && it.top==link.labelTop } ?: return null
        if(rawDate===rawLabel || rawDate.width<=0 || rawLabel.width<=0 || rawLabel.height<=0 ||
            KoreanDateParser.mentionedDates(rawDate.text,today).isEmpty() ||
            KoreanDateParser.mentionedDates(rawLabel.text,today).isNotEmpty() ||
            rawLabel.text.count(Char::isLetter)<2 || standaloneTime(rawLabel.text) || ScheduleSemantics.nonEvent(rawLabel.text))return null
        return positioned.singleOrNull { it.left==rawLabel.left && it.top==rawLabel.top &&
            it.text==rawLabel.text }
    }
}
