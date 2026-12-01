package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** 일자 표제와 시각표의 행/열을 연결한다. 여러 날짜는 명시적인 구역 경계가 있을 때만 나눈다. */
internal object TimetableExtractor {
    private val clockRange=Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private val pointClock=Regex("^\\s*(?:오전|오후)\\s*\\d{1,2}\\s*시(?:\\s*\\d{1,2}\\s*분)?")
    private val colonPoint=Regex("^\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d(?!\\d)")
    private val partLabel=Regex("^\\d+부$")
    private val forbidden=Regex("문의|연락|전화|운영시간|상담시간|업무시간|월[~〜–—-]금|주말|매일|입구|대회의실|대강당|국제관|로비|이벤트홀")

    fun supplement(source: RecognizedText, events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        if(source.lines.none { it.width>0 })return events
        val main=events.filter { it.role==ScheduleRole.EVENT && it.startAt!=null &&
            // 기간의 끝만 따로 읽힌 조각은 다른 프로그램의 기준 날짜가 될 수 없다.
            !Regex("^[~〜～]").containsMatchIn(it.evidenceText.orEmpty().trim()) &&
            (it.endAt==null || it.endAt?.toLocalDate()==it.startAt?.toLocalDate()) }
        val days=main.map { it.startAt!!.toLocalDate() }.distinct()
        if(days.size!=1)return MultiDayAgendaExtractor.apply(source,events,today)
        // 시작 시각만 있는 프로그램은 같은 열에 3행 이상 반복되고 표제가 있는 경우에만 사용한다.
        val pointRows=source.lines.filter { colonPoint.containsMatchIn(it.text) && !clockRange.containsMatchIn(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
        val ranges=source.lines.filter { clockRange.containsMatchIn(it.text) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
        val cards=TimetableLabels.horizontalCards(ranges,source.lines)
        if(cards.isEmpty() && !Regex("프로그램|행사.*일정|시간|내용|훈련|강연|네트워킹|포럼|(?i:program)|\\d+부").containsMatchIn(source.text))return events
        val openPoints=pointRows.filter { row ->
            Regex("^\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*$").matches(row.text) &&
                ranges.filter { abs(it.left-row.left)<=maxOf(it.height,row.height)*.8 ||
                    abs(it.left+it.width/2.0-row.left-row.width/2.0)<=maxOf(it.height,row.height)*.8 }.let { column ->
                    column.size>=3 && row.top>=column.minOf { it.top }-row.height*5 &&
                        row.top<=column.maxOf { it.top+it.height }+row.height*3 }
        }
        val programPoints=(pointRows.filter { row ->
            val column=pointRows.filter { abs(it.left-row.left)<=maxOf(it.height,row.height)*.8 }
            column.size>=3 && source.lines.any { header ->
                Regex("^(?:주요\\s*)?프로그램$|^PROGRAM$",RegexOption.IGNORE_CASE).matches(header.text.trim()) &&
                    abs(header.left-row.left)<=maxOf(header.height,row.height) &&
                    header.top<column.minOf { it.top } && column.minOf { it.top }-header.top-header.height<=header.height*2 }
        }+openPoints).toSet()
        val candidates=source.lines.map { clockReading(it,source.lines) }.filter { (clockRange.containsMatchIn(it.text) || pointClock.containsMatchIn(it.text) || it in programPoints) &&
            KoreanDateParser.mentionedDates(it.text,today).isEmpty() && !forbidden.containsMatchIn(it.text.replace(" ","")) }
            .distinctBy { listOf(it.top,it.left,clockRange.find(it.text)?.value) }
        if(candidates.size<2)return events
        val day=days.single()
        // 시간 왼쪽의 항목 열이 여러 행에 반복되면 오른쪽은 설명/비고 열이다.
        fun leftLabel(clock:TextLine)=source.lines.filter { it!==clock &&
            it.left+it.width<=clock.left+3 && clock.left-it.left-it.width<=clock.height*10 &&
            abs(centerY(it)-centerY(clock))<=maxOf(it.height,clock.height)*.65 &&
            label(it.text) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
            .maxByOrNull { it.left+it.width }
        val labels=candidates.mapNotNull(::leftLabel)
        val leftTitleColumn=labels.size>=2 && labels.any { a -> labels.count { b -> abs(a.left-b.left)<maxOf(a.height,b.height)*2 }>=2 }
        val additions=candidates.mapNotNull { clock ->
            val range=clockRange.find(clock.text) ?: pointClock.find(clock.text) ?: colonPoint.find(clock.text) ?: return@mapNotNull null
            val found=KoreanDateParser.parse("$day ${range.value}",today)
            if(found.start==null)return@mapNotNull null
            if(found.end==null && main.any { it.startAt==found.start && it.endAt!=null })return@mapNotNull null
            val ownLabel=clock.text.substring(range.range.last+1).trim(' ','|','·',':')
                .takeIf { label(it) && !Regex("^['’]?\\d+").containsMatchIn(it) }
            val ownPrefix=clock.text.substring(0,range.range.first).trim(' ','|','·',':')
                .takeIf(::label)?.let { Regex("^\\d+부").find(it)?.value ?: it }
            // '1부' 아래 여러 내용이 들어간 병합 셀은 개별 항목에 전체 시간을 복제하지 않는다.
            val part=source.lines.filter { partLabel.matches(it.text.trim()) &&
                it.top<clock.top && clock.top-it.top<clock.height*2.5 && overlapsX(it,clock) }
                .maxByOrNull { it.top }
            val right=TimetableLabels.rightSeed(clock,candidates,source.lines,::label)
            val below=source.lines.filter { it!==clock && it.top>=clock.top+clock.height*.8 &&
                it.top-clock.top<=clock.height*3.5 && overlapsX(it,clock) && label(it.text) }
                .minByOrNull { it.top }
            val chosen=cards[clock] ?: (if(clock in programPoints)ownLabel ?: right?.text else null) ?: ownPrefix ?: TimetableLabels.aboveClock(clock,candidates,source.lines) ?:
                (if(leftTitleColumn)leftLabel(clock)?.text else null) ?: ownLabel ?: part?.text ?: right?.let { cellLabel(it,clock,candidates,source.lines) } ?: below?.text ?: return@mapNotNull null
            val title=TimetableLabels.clean(chosen).let {
                when {
                    it.startsWith("경계경보")->"경계경보 발령"
                    it.startsWith("경보해제")->"경보 해제"
                    else->it
                }
            }
            main.first().copy(title=title,startAt=found.start,endAt=found.end,timeSpecified=true,
                role=ScheduleRole.EVENT,source=ExtractedEvent.Source.REGEX,dateInherited=true,
                evidenceText=main.first().evidenceText+"\n"+clock.text+"\n"+chosen,
                needsReview=clock.requiresReview || main.any { it.needsReview })
        }
        // 다른 위치에 반복된 '일시'는 표에 적힌 구체 이름으로 바꾼다. 별도 단계는 그대로 둔다.
        // 등록/클로징처럼 끝이 없는 부대 순서가 앞뒤에 있어도 본행사 구간은 세션과 중복이다.
        val start=additions.filter { it.endAt!=null }.mapNotNull { it.startAt }.minOrNull()
        val end=additions.mapNotNull { it.endAt }.maxOrNull()
        fun coveredBySessions(event:ExtractedEvent):Boolean {
            val from=event.startAt ?: return false
            val to=event.endAt ?: return false
            if(event.title !in setOf("행사","일시","일자","행사일시"))return false
            val inside=additions.filter { it.startAt!=null && it.endAt!=null &&
                !it.startAt!!.isBefore(from) && !it.endAt!!.isAfter(to) }.sortedBy { it.startAt }
            return inside.size>=3 && inside.first().startAt==from && inside.last().endAt==to &&
                inside.zipWithNext().all { (a,b)->a.endAt==b.startAt }
        }
        val kept=events.filterNot { event -> additions.size>=3 && event.role==ScheduleRole.EVENT &&
            (coveredBySessions(event) || (event.startAt==start && event.endAt!=null && event.endAt==end && additions.none { it.startAt==event.startAt && it.endAt==event.endAt }) ||
                (cards.size>=3 && event.endAt==end && event.startAt!=null && start!=null && event.startAt!!<=start &&
                    java.time.Duration.between(event.startAt,start).toMinutes() in 0..15 &&
                    additions.none { it.startAt==event.startAt && it.endAt==event.endAt }) ||
                (event.title in setOf("행사","일시","일자") && event.endAt==null && programPoints.size>=3 &&
                    additions.any { it.startAt==event.startAt && it.endAt==null })) }
        return (kept+additions).distinctBy { listOf(it.title?.replace(" ",""),it.role,it.startAt,it.endAt) }
    }

    private fun clockReading(line:TextLine,lines:List<TextLine>):TextLine {
        if(clockRange.containsMatchIn(line.text))return line
        val alternative=line.alternatives.firstOrNull { clockRange.containsMatchIn(it) }
        if(alternative!=null) {
            val alternativeRange=clockRange.find(alternative)!!.value.filterNot(Char::isWhitespace)
            // 다른 OCR의 한 행 전체가 제목 셀의 대안에 들어오기도 한다.
            // 왼쪽에 같은 시각 셀이 있으면 제목 좌표로 또 하나의 시각 행을 만들지 않는다.
            val existingClock=lines.any { other -> other!==line && other.left<line.left &&
                abs(centerY(other)-centerY(line))<=maxOf(other.height,line.height)*.75 &&
                clockRange.find(other.text)?.value?.filterNot(Char::isWhitespace)==alternativeRange }
            if(!existingClock)return line.copy(text=alternative)
        }
        // 세로 구분선을 1로 읽은 경우, 다른 OCR에도 같은 시각과 구분선이 있을 때만 복원한다.
        for(other in line.alternatives) {
            val start=Regex("[|ㅣ]\\s*((?:[01]\\d|2[0-3]):[0-5]\\d)").find(other)?.groupValues?.get(1) ?: continue
            val repaired=line.text.replace("1$start","|$start")
            if(repaired!=line.text && clockRange.containsMatchIn(repaired))return line.copy(text=repaired)
        }
        return line
    }

    /** 시각 셀의 행 경계 안에서 조각난 내용 셀을 묶는다. 오른쪽 비고 칸은 건너뛰지 않는다. */
    private fun cellLabel(seed:TextLine,clock:TextLine,clocks:List<TextLine>,lines:List<TextLine>):String {
        val previous=clocks.filter { it!==clock && overlapsX(it,clock) && centerY(it)<centerY(clock) }.maxByOrNull(::centerY)
        val next=clocks.filter { it!==clock && overlapsX(it,clock) && centerY(it)>centerY(clock) }.minByOrNull(::centerY)
        val top=previous?.let { (centerY(it)+centerY(clock))/2 } ?: clock.top-clock.height*2.0
        val bottom=next?.let { (centerY(it)+centerY(clock))/2 } ?: clock.top+clock.height*3.0
        val available=lines.filter { it.left>=maxOf(clock.left+clock.width-clock.height*.75,seed.left-seed.height*.75) && centerY(it)>top && centerY(it)<bottom &&
            !TimetableLabels.excluded(it.text) && !TimetableLabels.isSpeaker(it.text) &&
            (label(it.text) || it.text.trim().matches(Regex("\\d+:\\d+"))) }
        val group=mutableListOf(seed)
        var changed=true
        while(changed && group.size<12) {
            val additions=available.filter { it !in group && group.any { other ->
                val h=maxOf(it.height,other.height)
                val horizontalGap=maxOf(it.left,other.left)-minOf(it.left+it.width,other.left+other.width)
                val verticalGap=maxOf(it.top,other.top)-minOf(it.top+it.height,other.top+other.height)
                (abs(centerY(it)-centerY(other))<=h*.4 && horizontalGap in 0..(h*.65).toInt()) ||
                    ((abs(it.left-seed.left)<=h*.75 || abs(it.left+it.width/2.0-seed.left-seed.width/2.0)<=h*1.5) &&
                        overlapsX(it,other) && verticalGap in (-h*.4).toInt()..(h*.6).toInt())
            } }
            group+=additions;changed=additions.isNotEmpty()
        }
        val korean=group.filter { it.text.any { c -> c in '가'..'힣' } }
        // 위쪽 한국어 이름 아래에 영어 번역이 병기된 셀은 한 이름만 쓴다.
        val selected=if(korean.isNotEmpty() && group.any { it.text.startsWith('(') })korean else group
        return selected.sortedWith(compareBy<TextLine> { (centerY(it)/maxOf(1.0,seed.height*.7)).toInt() }.thenBy { it.left })
            .joinToString(" ") { it.text }.trim()
    }

    private fun label(text: String): Boolean {
        val value=text.trim(' ','|','·',':','•')
        return value.length in 2..120 && value.any(Char::isLetter) && !TimetableLabels.excluded(value) &&
            !ActivityExtractor.hasTime(value) && !forbidden.containsMatchIn(value.replace(" ","")) &&
            value !in setOf("시간","내용","장소","비고","주요내용","프로그램") &&
            !Regex("https?://|@|20\\d{2}[./년]").containsMatchIn(value)
    }
    private fun overlapsX(a: TextLine,b: TextLine)=
        minOf(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)>minOf(a.width,b.width)*.55
    private fun centerY(line: TextLine)=line.top+line.height/2.0
}
