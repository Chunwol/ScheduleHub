package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

internal object StructuredScheduleExtractor {
    private val leadingClock=Regex("^\\s*((?:오전|오후)?\\s*\\d{1,2}\\s*시(?:\\s*\\d{1,2}\\s*분)?|\\d{1,2}:\\d{2})\\s*(.+)$")
    private val sharedClock=Regex("[월화수목금토일](?:요일)?[)）\\s]*((?:\\d{1,2}[시사]|\\d{1,2}:\\d{2})\\s*[~〜–—-]\\s*(?:\\d{1,2}시|\\d{1,2}:\\d{2}))")
    private val affiliation=Regex("교수|학과장|소장|대학교|작가|대표|회장|부사장|디자이너|아티스트|박사")

    fun apply(source: RecognizedText, initial: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        if(source.lines.none { it.width>0 })return initial
        return series(source,dateRows(source,initial,today),today)
    }

    private fun dateRows(source: RecognizedText,initial:List<ExtractedEvent>,today:LocalDate): List<ExtractedEvent> {
        if(!Regex("설명회|프로그램|시간표").containsMatchIn(source.text))return initial
        val anchors=source.lines.filter { line -> dateOnly(line.text,today) }
        val groups=mutableListOf<MutableList<TextLine>>()
        anchors.sortedBy { it.left }.forEach { line ->
            val group=groups.firstOrNull { abs(it.first().left-line.left)<maxOf(it.first().height,line.height) }
            if(group==null)groups+=mutableListOf(line)else group+=line
        }
        val result=initial.toMutableList()
        groups.filter { it.size>=3 }.forEach { unsorted ->
            val group=unsorted.sortedBy { it.top }
            val nextColumn=groups.filter { it.first().left>group.first().left+group.first().width }
                .minOfOrNull { it.first().left } ?: Int.MAX_VALUE
            val clocks=source.lines.filter { line -> leadingClock.matches(line.text) &&
                line.left>=group.first().left+group.first().width && line.left<nextColumn &&
                line.top>=group.first().top-group.first().height*3 && line.top<=group.last().top+group.last().height*3 }
            if(clocks.size<3)return@forEach
            val dates=group.associateWith { KoreanDateParser.mentionedDates(it.text,today).single() }
            val added=mutableListOf<ExtractedEvent>()
            group.forEachIndexed { index,anchor ->
                val before=group.getOrNull(index-1)?.let { (centerY(it)+centerY(anchor))/2 } ?: (anchor.top-anchor.height*3).toDouble()
                val after=group.getOrNull(index+1)?.let { (centerY(it)+centerY(anchor))/2 } ?: (anchor.top+anchor.height*3).toDouble()
                clocks.filter { centerY(it)>=before && centerY(it)<after }.forEach { line ->
                    val match=leadingClock.matchEntire(line.text)!!
                    val title=match.groupValues[2].trim()

                    if(Regex("^[~〜–—-]\\s*\\d").containsMatchIn(title))return@forEach
                    if(title.length<2 || !title.any(Char::isLetter))return@forEach
                    val found=KoreanDateParser.parse("${dates.getValue(anchor)} ${match.groupValues[1]}",today)
                    added+=ExtractedEvent(title=title,startAt=found.start,endAt=found.end,timeSpecified=true,
                        role=ScheduleRole.EVENT,source=ExtractedEvent.Source.REGEX,dateInherited=true,
                        evidenceText=anchor.text+"\n"+line.text,needsReview=anchor.requiresReview || line.requiresReview)
                }
            }
            if(added.size<3)return@forEach

            val days=dates.values.toSet()
            result.removeAll { e -> e.timeSpecified!=true && e.startAt?.toLocalDate() in days &&
                (e.endAt==null || e.endAt?.toLocalDate()==e.startAt?.toLocalDate()) &&
                e.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT) }
            result+=added
        }
        val allDates=anchors.flatMap { KoreanDateParser.mentionedDates(it.text,today) }.toSet()
        if(result.size>initial.size && allDates.size>=3)result.removeAll { e -> e.role==ScheduleRole.EVENT &&
            e.startAt?.toLocalDate()==allDates.minOrNull() && e.endAt?.toLocalDate()==allDates.maxOrNull() }
        return result
    }

    private fun series(source:RecognizedText,initial:List<ExtractedEvent>,today:LocalDate): List<ExtractedEvent> {
        if(!Regex("강연|마스터클래스|총\\s*\\d+\\s*강|교수").containsMatchIn(source.text))return initial

        val common=source.lines.mapNotNull { line -> sharedClock.find(line.text)?.groupValues?.get(1)
            ?.replace(Regex("(?<=\\d)사"),"시")?.replace(" ","")?.replace(Regex("[〜–—-]"),"~") }.distinct()
        if(common.size!=1)return initial
        val applicationDays=initial.filter { it.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) }
            .mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val cards=source.lines.filter { line ->
            val dates=KoreanDateParser.mentionedDates(line.text,today)
            dates.size==1 && dates.single() !in applicationDays && !ActivityExtractor.hasTime(line.text) &&
                !ScheduleSemantics.nonEvent(line.text) && ScheduleSemantics.role(line.text)==ScheduleRole.UNKNOWN }
        if(cards.size<3)return initial
        val bottom=source.lines.maxOf { it.top+it.height }
        val added=cards.mapNotNull { anchor ->
            val right=cards.filter { it!==anchor && abs(it.top-anchor.top)<anchor.height*1.5 && it.left>anchor.left+anchor.height }
                .minOfOrNull { it.left-anchor.height*.25 } ?: Double.MAX_VALUE
            val nextTop=cards.filter { it.top>anchor.top+anchor.height && abs(it.left-anchor.left)<anchor.height*2 }
                .minOfOrNull { it.top } ?: bottom
            val body=source.lines.filter { line -> line!==anchor && line.top>=anchor.top+anchor.height*.8 &&
                line.top<minOf(nextTop.toDouble(),anchor.top+anchor.height*7.0) &&
                line.left>=anchor.left-anchor.height*.5 && line.left<right &&
                abs(line.left-anchor.left)<anchor.height*2 && !line.text.startsWith('#') &&
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() }
                .sortedBy { it.top }
            val affiliationBottom=body.filter { affiliation.containsMatchIn(it.text) }
                .maxOfOrNull { it.top+it.height } ?: anchor.top+anchor.height
            val titleLines=body.filter { it.top>=affiliationBottom-2 && it.height>=anchor.height*.65 &&
                !affiliation.containsMatchIn(it.text) && !Regex("^신청|^수강|^문의|^정원|https?://|#").containsMatchIn(it.text) }
            val consecutive=mutableListOf<TextLine>()
            for(line in titleLines) {
                val previous=consecutive.lastOrNull()
                if(previous!=null && line.top-previous.top-previous.height>maxOf(previous.height,line.height)*1.2)break
                consecutive+=line
                if(consecutive.size==3)break
            }
            val title=consecutive.joinToString(" ") { it.text }.trim()
            if(title.length !in 3..120)return@mapNotNull null
            val day=KoreanDateParser.mentionedDates(anchor.text,today).single()
            val found=KoreanDateParser.parse("$day ${common.single()}",today)
            ExtractedEvent(title=title,startAt=found.start,endAt=found.end,timeSpecified=true,role=ScheduleRole.EVENT,
                source=ExtractedEvent.Source.REGEX,evidenceText=anchor.text+"\n"+title+"\n"+common.single(),
                needsReview=anchor.requiresReview || consecutive.any { it.requiresReview })
        }
        if(added.size<3)return initial
        val days=added.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val allDays=cards.flatMap { KoreanDateParser.mentionedDates(it.text,today) }.toSet()
        return initial.filterNot { e -> e.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT) &&
            ((e.startAt?.toLocalDate() in days && e.endAt==null && e.timeSpecified!=true) ||
                (e.startAt?.toLocalDate()==allDays.minOrNull() && e.endAt?.toLocalDate()==allDays.maxOrNull())) }+added
    }

    private fun dateOnly(text:String,today:LocalDate):Boolean {
        val parsed=KoreanDateParser.parse(text,today)
        if(parsed.start==null || parsed.matchedRanges.size!=1 || ActivityExtractor.hasTime(text))return false
        val rest=text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）월화수목금토일요일]"),"")
        return rest.isEmpty()
    }
    private fun centerY(line:TextLine)=line.top+line.height/2.0
}

internal object TimetableExtractor {
    private val clockRange=Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private val pointClock=Regex("^\\s*(?:오전|오후)\\s*\\d{1,2}\\s*시(?:\\s*\\d{1,2}\\s*분)?")
    private val colonPoint=Regex("^\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d(?!\\d)")
    private val partLabel=Regex("^\\d+부$")
    private val forbidden=Regex("문의|연락|전화|운영시간|상담시간|업무시간|월[~〜–—-]금|주말|매일|입구|대회의실|대강당|국제관|로비|이벤트홀")

    fun supplement(source: RecognizedText, events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        if(source.lines.none { it.width>0 })return events
        val main=events.filter { it.role==ScheduleRole.EVENT && it.startAt!=null &&

            !Regex("^[~〜～]").containsMatchIn(it.evidenceText.orEmpty().trim()) &&
            (it.endAt==null || it.endAt?.toLocalDate()==it.startAt?.toLocalDate()) }
        val days=main.map { it.startAt!!.toLocalDate() }.distinct()
        if(days.size!=1)return MultiDayAgendaExtractor.apply(source,events,today)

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

            val existingClock=lines.any { other -> other!==line && other.left<line.left &&
                abs(centerY(other)-centerY(line))<=maxOf(other.height,line.height)*.75 &&
                clockRange.find(other.text)?.value?.filterNot(Char::isWhitespace)==alternativeRange }
            if(!existingClock)return line.copy(text=alternative)
        }

        for(other in line.alternatives) {
            val start=Regex("[|ㅣ]\\s*((?:[01]\\d|2[0-3]):[0-5]\\d)").find(other)?.groupValues?.get(1) ?: continue
            val repaired=line.text.replace("1$start","|$start")
            if(repaired!=line.text && clockRange.containsMatchIn(repaired))return line.copy(text=repaired)
        }
        return line
    }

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

internal object TimetableLabels {
    private val affiliation=Regex("병원|대학교|대학원|(?:의학|공학|이비인후|외|피부|영상의학)과|교실|주임교수")
    private val shortName=Regex("[가-힣]{2,5}|[A-Z]+(?:[ -][A-Z]+){1,4}")
    private val badge=Regex("Global|Keynote|Special|[가-힣\\s]*(?:전문\\s*)?강연\\s*\\d+",RegexOption.IGNORE_CASE)
    private val section=Regex("Session\\s*[IVXl1-9]+",RegexOption.IGNORE_CASE)
    private val speaker=Regex("(?:대표(?:회장)?|본부장|책임|교수|실장|센터장|위원|부의장|CEO)$|\\s[|I]\\s.*(?:President|Professor|Director|Officer|Head|Founder)",RegexOption.IGNORE_CASE)
    fun excluded(text:String)=section.matches(text.trim()) || text.trim().uppercase(java.util.Locale.ROOT) in setOf("TIME","TABLE","TIMETABLE")

    fun horizontalCards(clocks:List<TextLine>,lines:List<TextLine>):Map<TextLine,String> {
        val result=linkedMapOf<TextLine,String>()
        for(clock in clocks) {
            val peers=clocks.filter { abs(center(it)-center(clock))<=maxOf(it.height,clock.height)*.8 }.sortedBy { it.left }
            if(peers.size<3 || peers.zipWithNext().any { (a,b)->a.left+a.width>=b.left })continue
            val stride=peers.zipWithNext().map { (a,b)->b.left-a.left }.sorted().let { it[it.size/2] }
            val right=peers.firstOrNull { it.left>clock.left }?.left ?: (clock.left+stride)
            val choices=lines.filter { line -> line!==clock && line.top+line.height<=clock.top &&
                clock.top-line.top<=clock.height*5 && abs(line.left-clock.left)<=clock.height &&
                line.left+line.width<right-clock.height*.5 && line.height>=clock.height*.95 &&
                line.text.length in 3..80 && line.text.any(Char::isLetter) && !isSpeaker(line.text) &&
                !excluded(line.text) && !ActivityExtractor.hasTime(line.text) &&
                !Regex("\\d+[./월]|20\\d{2}|PROGRAM|시간|내용",RegexOption.IGNORE_CASE).containsMatchIn(line.text)
            }.sortedByDescending { it.top }
            val seed=choices.firstOrNull()?.takeIf { clock.top-it.top-it.height<=clock.height*1.5 } ?: continue
            val group=mutableListOf(seed)
            for(line in choices.drop(1)) {
                if(group.size>=3 || group.last().top-line.top-line.height>maxOf(group.last().height,line.height)*.6)break
                group+=line
            }
            result[clock]=group.asReversed().joinToString(" ") { it.text }
        }
        return result.takeIf { it.size>=3 } ?: emptyMap()
    }

    fun aboveClock(clock:TextLine,clocks:List<TextLine>,lines:List<TextLine>):String? {

        val groupNames=lines.filter { Regex("^(?:개회|발제|토론|종합토론|폐회)$").matches(it.text.trim()) &&
            clocks.any { row -> it.top<row.top && row.top-it.top<=row.height*8 &&
                abs(it.left-row.left)<=row.height &&
                clocks.none { previous -> previous!==row && previous.top>it.top && previous.top<row.top &&
                    abs(previous.left-row.left)<=row.height } } }
        if(groupNames.size>=2)groupNames.filter { it.top<clock.top && clock.top-it.top<=clock.height*8 &&
            abs(it.left-clock.left)<=clock.height &&
            clocks.none { previous -> previous!==clock && previous.top>it.top && previous.top<clock.top &&
                abs(previous.left-clock.left)<=clock.height } }.maxByOrNull { it.top }?.let { return it.text.trim() }
        val previous=clocks.filter { it.top<clock.top && abs(it.left-clock.left)<clock.height*2 }.maxOfOrNull { it.top+it.height } ?: 0
        val choices=lines.filter { it.top+it.height<=clock.top+clock.height*.2 && it.top>previous &&
            clock.top-it.top<=clock.height*3.5 && abs(it.left-clock.left)<=clock.height*.75 &&
            it.left+it.width<=clock.left+clock.width+clock.height && it.text.length in 3..32 &&
            it.text.any(Char::isLetter) && !ActivityExtractor.hasTime(it.text) &&
            !Regex("\\d+[./월]|20\\d{2}|PROGRAM|시간|내용",RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
            .sortedByDescending { it.top }
        val seed=choices.firstOrNull()?.takeIf { clock.top-it.top-it.height<=clock.height } ?: return null

        if(clocks.count { other -> lines.any { line -> line.top+line.height<=other.top+other.height*.2 &&
            other.top-line.top-line.height in 0..other.height && abs(line.left-other.left)<other.height*.75 &&
            line.text.any(Char::isLetter) && !ActivityExtractor.hasTime(line.text) && line.text.length in 3..32 } }<2)return null
        val group=mutableListOf(seed)
        for(line in choices.drop(1)) {
            val last=group.last()
            if(last.top-line.top-line.height>maxOf(last.height,line.height)*.4)break
            group+=line
        }
        return group.asReversed().joinToString(" ") { it.text }
    }

    fun rightSeed(clock:TextLine,clocks:List<TextLine>,lines:List<TextLine>,valid:(String)->Boolean):TextLine? {
        val row=lines.filter { it!==clock && it.left>=clock.left+clock.width-clock.height*.75 &&
            abs(center(it)-center(clock))<maxOf(it.height,clock.height)*.75 && valid(it.text) && !excluded(it.text) }
            .sortedBy { it.left }
        val first=row.firstOrNull() ?: return null

        val nameColumn=shortName.matches(first.text.trim()) && row.drop(1).any { affiliation.containsMatchIn(it.text) } &&
            clocks.count { other -> lines.any { name -> abs(center(name)-center(other))<maxOf(name.height,other.height)*.75 &&
                abs(name.left+name.width/2.0-first.left-first.width/2.0)<maxOf(name.height,first.height)*2 && shortName.matches(name.text.trim()) } }>=3
        if(nameColumn) {
            val department=row.drop(1).first { affiliation.containsMatchIn(it.text) }
            return row.firstOrNull { it.left>=department.left+department.width-clock.height*.5 && !affiliation.containsMatchIn(it.text) }
                ?: lines.filter { it.left>=department.left+department.width-clock.height*.5 &&
                    abs(center(it)-center(clock))<=clock.height*1.4 && valid(it.text) && !excluded(it.text) }
                    .minByOrNull { abs(center(it)-center(clock)) }
                ?: first
        }
        if(badge.matches(first.text.trim())) {
            val next=row.drop(1).firstOrNull() ?: return first

            if(isSpeaker(next.text) || Regex("(?i),\\s*(?:University|Institute|College)\\b").containsMatchIn(next.text))return first
            return next
        }
        return first
    }

    fun clean(text:String):String {
        val value=text.trim(' ','|','·',':','•').trimEnd(' ','(','（')
            .replace(Regex("^PART\\s*[IilVvXx0-9]+\\s*[:：]\\s*(?=\\S)",RegexOption.IGNORE_CASE),"")

        if(value.replace(" ","").matches(Regex("개회사(?:및|[·/])?축사")))return "개회사 축사"
        return Regex("^(개회사|폐회사)(?:\\s|$)").find(value)?.groupValues?.get(1) ?: value
    }
    fun isSpeaker(text:String)=speaker.containsMatchIn(text.trim())
    private fun center(line:TextLine)=line.top+line.height/2.0
}

internal object MultiDayAgendaExtractor {
    private val range=Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val headings=source.lines.filter { line -> line.width>0 && line.height>0 &&
            KoreanDateParser.mentionedDates(line.text,today).size==1 && !ActivityExtractor.hasTime(line.text) &&
            !ScheduleSemantics.nonEvent(line.text) &&
            ScheduleSemantics.role(line.text) in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) }
        if(headings.size<2)return events
        data class Section(val heading:TextLine,val day:LocalDate,val lines:List<TextLine>)
        val sections=headings.mapNotNull { heading ->
            val next=headings.filter { it!==heading && it.top>heading.top &&
                abs(it.left-heading.left)<=maxOf(it.height,heading.height)*2 }
                .minOfOrNull { it.top } ?: Int.MAX_VALUE
            val right=headings.filter { it!==heading && it.left>heading.left+heading.width &&
                abs(it.top-heading.top)<=maxOf(it.height,heading.height)*2 }.minOfOrNull { it.left } ?: Int.MAX_VALUE
            val lines=source.lines.filter { it!==heading && it.top>=heading.top+heading.height*.7 && it.top<next &&
                it.left>=heading.left-heading.height*2 && it.left<right }
            val clocks=lines.filter { range.containsMatchIn(it.text) &&
                KoreanDateParser.mentionedDates(it.text,today).isEmpty() }

            if(clocks.size<2 || clocks.none { a -> clocks.count { b -> abs(a.left-b.left)<=maxOf(a.height,b.height)*2 }>=2 })null
            else Section(heading,KoreanDateParser.mentionedDates(heading.text,today).single(),lines)
        }
        if(sections.map { it.day }.distinct().size<2)return events
        val additions=sections.flatMap { section ->
            val anchor=ExtractedEvent(title=section.heading.text,startAt=section.day.atStartOfDay(),
                role=ScheduleRole.EVENT,timeSpecified=false,source=ExtractedEvent.Source.REGEX,
                evidenceText=section.heading.text,needsReview=section.heading.requiresReview)

            val local=source.copy(lines=listOf(section.heading)+section.lines.filter { line ->
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() })
            TimetableExtractor.supplement(local,listOf(anchor),today).filter { it!==anchor && it.timeSpecified==true }
        }
        if(additions.isEmpty())return events
        val days=additions.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        val first=days.minOrNull();val last=days.maxOrNull()
        return events.filterNot { event ->
            val duplicateHeader=sections.any { section -> event.evidenceText.orEmpty().contains(section.heading.text) &&
                additions.any { addition -> addition.startAt==event.startAt && addition.endAt==event.endAt } }
            event.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) && (duplicateHeader ||
                (event.timeSpecified!=true && ((event.startAt?.toLocalDate() in days && event.endAt==null) ||
                    (event.startAt?.toLocalDate()==first && event.endAt?.toLocalDate()==last))))
        }+additions
    }
}

internal object InlineAgendaExtractor {
    private val clock=Regex("(?<!\\d)(?:오전|오후)?\\s*\\d{1,2}(?:\\s*시[|ㅣ]?(?:\\s*\\d{1,2}\\s*분)?|:[0-5]\\d)")
    private val venue=Regex("(?:[A-Za-z0-9가-힣]+(?:회관|교육센터|금융타워|연구동|실험동)|[A-Z]\\d+\\s*\\d+호).*$")
    private val action=Regex("랩투어|오픈랩|교수면담|연구실면담|설명회")

    fun apply(source:RecognizedText,initial:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(!source.text.contains("설명회") || source.lines.none { it.width>0 })return initial
        val anchors=source.lines.filter { line ->
            KoreanDateParser.mentionedDates(line.text,today).size==1 && clock.containsMatchIn(line.text) &&
                line.text.trim().firstOrNull()?.isDigit()==true &&
                ScheduleSemantics.role(line.text) !in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION,ScheduleRole.REVIEW) }
        if(anchors.size<3)return initial
        val additions=mutableListOf<ExtractedEvent>()
        val replaced=mutableSetOf<ExtractedEvent>()
        for(anchor in anchors) {
            val parsed=KoreanDateParser.parse(anchor.text,today)
            val date=parsed.start?.toLocalDate() ?: continue
            val lastDateEnd=parsed.matchedRanges.maxOfOrNull { it.last } ?: continue
            val own=slots(anchor.text.substring(lastDateEnd+1),anchor,source,date,today)
            if(own.isEmpty())continue
            additions+=own

            initial.filter { e -> e.startAt?.toLocalDate()==date && e.evidenceText?.contains(anchor.text)==true }
                .forEach { replaced+=it }
            val nextDate=anchors.filter { it!==anchor && abs(it.left-anchor.left)<anchor.height*2 && it.top>anchor.top }
                .minOfOrNull { it.top } ?: Int.MAX_VALUE
            val continuation=source.lines.filter { line -> line.top>anchor.top && line.top<minOf(nextDate,anchor.top+anchor.height*2) &&
                line.left>anchor.left && line.left<anchor.left+anchor.width &&
                KoreanDateParser.mentionedDates(line.text,today).isEmpty() && clock.find(line.text)?.range?.first==0 }
            for(line in continuation)additions+=slots(line.text,line,source,date,today)
        }
        return initial.filterNot { it in replaced }+additions
    }

    private fun slots(text:String,line:TextLine,source:RecognizedText,date:LocalDate,today:LocalDate):List<ExtractedEvent> {
        val matches=clock.findAll(text).toList()
        if(matches.zipWithNext().any { (a,b) -> text.substring(a.range.last+1,b.range.first).trim().matches(Regex("[~〜–—-]+")) })return emptyList()
        return matches.mapIndexedNotNull { index,match ->
            val tail=text.substring(match.range.last+1,matches.getOrNull(index+1)?.range?.first ?: text.length)
                .trim(' ','/','|','·')

            if(tail.isEmpty() || tail.matches(Regex("[~〜–—-]+")))return@mapIndexedNotNull null
            var title=tail.substringBefore('*').trim()
            if(title.contains("오픈램") && line.alternatives.any { it.contains("오픈랩") })title=title.replace("오픈램","오픈랩")
            val namedAction=action.find(title)
            val trailingStart=namedAction?.range?.last?.plus(1) ?: 0
            val place=venue.find(title,trailingStart)?.value
            if(place!=null)title=title.removeSuffix(place).trim()
            if(title.count(Char::isLetter)<2)return@mapIndexedNotNull null
            val hasAction=action.containsMatchIn(title)
            if(!hasAction) {

                val marker=source.lines.filter { it.text.startsWith('@') && it.left<line.left &&
                    line.left-it.left-it.width<line.height*6 && it.top<=line.top+line.height*.5 }
                    .maxByOrNull { it.top }
                val locality=marker?.let { mark ->
                    (listOf(mark.text)+mark.alternatives).map { it.removePrefix("@").trim() }
                        .firstOrNull { it in setOf("서울","포항","부산","대구","대전","광주","인천","울산","세종") }
                }
                if(locality==null && place==null)return@mapIndexedNotNull null
                title=listOfNotNull(title,locality,"설명회").joinToString(" ")
            }
            val found=KoreanDateParser.parse("$date ${match.value.replace("|","").replace("ㅣ","")}",today)
            if(found.start==null)return@mapIndexedNotNull null
            ExtractedEvent(title=title,startAt=found.start,endAt=null,timeSpecified=true,
                role=ScheduleRole.EVENT,source=ExtractedEvent.Source.REGEX,place=place,
                evidenceText="$date\n${line.text}",needsReview=line.requiresReview)
        }
    }
}

internal object QuotedDayAgenda {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val anchors=source.lines.filter { it.width>0 && ActivityExtractor.hasTime(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).size==1 }
        val replacements=mutableMapOf<ExtractedEvent,ExtractedEvent>()
        for(anchor in anchors) {
            val row=anchors.filter { abs(it.top-anchor.top)<=maxOf(it.height,anchor.height) }
            if(row.size<2)continue
            val found=KoreanDateParser.parse(anchor.text,today)
            val next=source.lines.filter { it.top>=anchor.top+anchor.height*.7 && it.top-anchor.top<=anchor.height*2 &&
                abs(it.left-anchor.left)<=anchor.height && it.width<=anchor.width*1.5 &&
                it.text.trim().matches(Regex("^[‘'\"“].{2,80}[’'\"”]$")) }.minByOrNull { it.top } ?: continue
            val event=events.singleOrNull { it.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) &&
                it.startAt==found.start && it.endAt==found.end } ?: continue
            replacements[event]=event.copy(title=next.text.trim().trim('‘','’','\'','"','“','”'),role=ScheduleRole.EVENT,
                evidenceText=event.evidenceText+"\n"+next.text,needsReview=event.needsReview || next.requiresReview)
        }
        if(replacements.size<2)return events
        val days=replacements.values.mapNotNull { it.startAt?.toLocalDate() }.toSet()
        return events.filterNot { e -> e.timeSpecified!=true && e.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN) &&
            e.startAt?.toLocalDate()==days.minOrNull() && e.endAt?.toLocalDate()==days.maxOrNull() &&
            days.size>=2 && e.evidenceText.orEmpty().count { it in '가'..'힣' }<=6 }
            .map { replacements[it] ?: it }
    }
}

internal object TableCellScheduleExtractor {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(source.tableCells.isEmpty())return events
        fun lines(cell:TextCell)=source.lines.filter(cell::contains).sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
        fun text(cell:TextCell)=lines(cell).joinToString("") { it.text }.replace(Regex("\\s+"),"")
        val names=source.tableCells.filter { text(it) in setOf("프로그램","프로그램명","교육명","과정명","행사명") }
        val dates=source.tableCells.filter { text(it) in setOf("운영일정","일정","일시","날짜","교육일정") }
        val replacements=mutableMapOf<ExtractedEvent,ExtractedEvent>()
        for(nameHeader in names) for(dateHeader in dates) {
            if(abs(nameHeader.top-dateHeader.top)>maxOf(nameHeader.height,dateHeader.height)*.2)continue
            val dateCells=source.tableCells.filter { it.top>=dateHeader.top+dateHeader.height && aligned(it,dateHeader) }
            for(dateCell in dateCells) {

                val nameCell=source.tableCells.singleOrNull { it.top>=nameHeader.top+nameHeader.height && aligned(it,nameHeader) &&
                    abs(it.top-dateCell.top)<=4 && abs(it.top+it.height-dateCell.top-dateCell.height)<=4 } ?: continue
                val name=lines(nameCell).joinToString(" ") { it.text }.trim()
                if(name.length !in 2..80 || KoreanDateParser.mentionedDates(name,today).isNotEmpty())continue
                val role=ScheduleSemantics.role(name)
                if(role==ScheduleRole.UNKNOWN)continue
                val originalLines=lines(dateCell)
                val consumed=mutableSetOf<TextLine>()
                val dateLines=originalLines.mapNotNull { line ->
                    if(line in consumed)return@mapNotNull null
                    val link=source.dateRangeLinks.firstOrNull { it.startLeft==line.left && it.startTop==line.top }
                    val end=link?.let { l -> originalLines.firstOrNull { it.left==l.endLeft && it.top==l.endTop } }
                    if(end==null)line else { consumed+=end;line.copy(text=line.text+" ~ "+end.text) }
                }
                for((index,line) in dateLines.withIndex()) {
                    val found=KoreanDateParser.parseAll(line.text,today).filter { it.start!=null }
                    if(found.isEmpty())continue
                    val modality=dateLines.take(index).lastOrNull()?.text?.trim()
                        ?.takeIf { it in setOf("온라인","오프라인","온·오프라인","온오프라인") }.orEmpty()
                    val title=listOf(modality,name).filter(String::isNotBlank).joinToString(" ")
                    for(date in found) for(event in events) {
                        if(event.startAt!=date.start || event.endAt!=date.end)continue
                        if(!event.evidenceText.orEmpty().replace(" ","").contains(line.text.replace(" ","")))continue
                        replacements[event]=event.copy(title=title,role=role,evidenceText="$title\n${line.text}")
                    }
                }
            }
        }
        return events.map { replacements[it] ?: it }
    }
    private fun aligned(a:TextCell,b:TextCell):Boolean =
        minOf(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)>=minOf(a.width,b.width)*.85
}

internal object ProgramTableRows {
    private val nameHeaders=setOf("활동내용","교육내용","프로그램명","행사명")
    private val dateHeaders=setOf("일정","일시","날짜","교육일정","활동일정")
    private val otherHeaders=setOf("구분","장소","비고")
    private val stops=setOf("문의","문의사항","지원방법","참가방법","활동혜택","참가대상","신청방법")
    private fun key(text:String)=text.filterNot(Char::isWhitespace)
    private fun center(line:TextLine)=line.top+line.height/2.0
    private fun centerX(line:TextLine)=line.left+line.width/2.0
    data class Row(val date:TextLine,val parsed:KoreanDateParser.Found,val title:String,val role:ScheduleRole,
        val place:String?,val evidence:String,val needsReview:Boolean) {
        val unitText get()="$title ${date.text}"
    }

    fun read(source:RecognizedText,today:LocalDate):List<Row> {
        val lines=source.lines.filter { it.width>0 && it.height>0 }
        val output=mutableListOf<Row>()
        for(name in lines.filter { key(it.text) in nameHeaders }) {
            val headers=lines.filter { abs(center(it)-center(name))<=maxOf(it.height,name.height)*.55 &&
                key(it.text) in nameHeaders+dateHeaders+otherHeaders }.sortedBy(::centerX)
            val dateHeader=headers.singleOrNull { key(it.text) in dateHeaders } ?: continue
            if(headers.size<3 || headers.none { key(it.text) in otherHeaders } ||
                headers.zipWithNext().any { (a,b) -> a.left+a.width>b.left })continue
            val tableBottom=lines.filter { it.top>name.top+name.height && key(it.text) in stops &&
                it.left<=headers.first().left+name.height*2 }.minOfOrNull { it.top } ?: Int.MAX_VALUE
            fun column(header:TextLine,line:TextLine):Boolean {
                val index=headers.indexOf(header)
                val x=centerX(header)
                val left=headers.getOrNull(index-1)?.let { (centerX(it)+x)/2 }
                    ?: (header.left-name.height*2.0)
                val right=headers.getOrNull(index+1)?.let { (centerX(it)+x)/2 }
                    ?: (header.left+header.width+name.height*2.0)
                return centerX(line)>left && centerX(line)<right
            }
            val dates=lines.mapNotNull { line ->
                if(line.top<=dateHeader.top+dateHeader.height || line.top>=tableBottom ||
                    line.top-dateHeader.top>dateHeader.height*30 || !column(dateHeader,line))return@mapNotNull null
                pureDate(line.text,today)?.let { line to it }
            }.sortedBy { center(it.first) }.let { candidates ->
                if(candidates.isEmpty() || candidates.first().first.top-dateHeader.top-dateHeader.height>dateHeader.height*3)emptyList()
                else {
                    val gap=candidates.zipWithNext().indexOfFirst { (a,b) ->
                        b.first.top-a.first.top>maxOf(a.first.height,b.first.height)*6 }
                    if(gap<0)candidates else candidates.take(gap+1)
                }
            }
            if(dates.size<3)continue
            val notice=lines.filter { note -> note.top+note.height<=name.top &&
                name.top-note.top-note.height<=name.height*2 &&
                centerX(note) in (headers.first().left.toDouble())..(headers.last().left+headers.last().width.toDouble()) &&
                Regex("^(?:아래|다음)(?:의)?일정.*(?:변동|변경).*(?:있음|있습니다|가능)")
                    .containsMatchIn(key(note.text).trimStart('※','*','·')) &&
                KoreanDateParser.mentionedDates(note.text,today).isEmpty()
            }.singleOrNull()
            for((index,pair) in dates.withIndex()) {
                val (date,parsed)=pair

                if(lines.count { key(it.text)==key(date.text) }!=1)continue
                val previous=dates.getOrNull(index-1)?.first
                val next=dates.getOrNull(index+1)?.first
                val top=previous?.let { (center(it)+center(date))/2 } ?: maxOf(name.top+name.height.toDouble(),center(date)-date.height*1.5)
                val bottom=next?.let { (center(it)+center(date))/2 } ?: minOf(tableBottom.toDouble(),center(date)+date.height*1.5)
                fun cell(header:TextLine)=lines.filter { it !in headers && center(it)>top && center(it)<bottom &&
                    column(header,it) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }.sortedBy { it.top }
                val bodies=cell(name)
                if(bodies.isEmpty() || bodies.size>4 || bodies.any { ScheduleSemantics.nonEvent(it.text) })continue
                val pieces=bodies.map { it.text.trim().trim('<','>','(',')','（','）','〈','〉','《','》') }

                val firstAction=pieces.indexOfFirst { ScheduleSemantics.role(it)!=ScheduleRole.UNKNOWN }
                val named=if(firstAction>0 && pieces.drop(firstAction).any { ScheduleSemantics.role(it)==ScheduleRole.EDUCATION } &&
                    bodies.take(firstAction).none { Regex("^[<（(〈《]").containsMatchIn(it.text.trim()) })pieces.drop(firstAction) else pieces
                val title=named.joinToString(" ").trim()
                val role=ScheduleSemantics.role(title)
                if(title.length !in 2..100 || role==ScheduleRole.UNKNOWN)continue
                val phase=headers.singleOrNull { key(it.text)=="구분" }?.let(::cell).orEmpty()
                val phaseRole=phase.singleOrNull()?.text?.let { if(key(it)=="현장")ScheduleRole.EVENT else ScheduleSemantics.role(it) }
                val conflict=phaseRole!=null && phaseRole!=ScheduleRole.UNKNOWN && phaseRole!=role
                val placeLines=headers.singleOrNull { key(it.text)=="장소" }?.let(::cell).orEmpty()
                val place=placeLines.joinToString(" ") { it.text }.takeIf { it.length in 2..100 }
                val evidence=(listOf("$title ${date.text}")+phase.map { "구분: ${it.text}" }+
                    bodies.map { "활동내용: ${it.text}" }+placeLines.map { "장소: ${it.text}" }+listOfNotNull(notice?.text)).joinToString("\n")
                output+=Row(date,parsed,title,role,place,evidence,conflict || notice!=null ||
                    (headers+listOf(date)+phase+bodies+placeLines).any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                    PrintedWeekdayGuard.conflicts(date.text,today))
            }
        }

        return output.groupBy { it.date }.values.mapNotNull { group -> group.distinct().singleOrNull() }
    }

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val rows=read(source,today)
        return events.map { event ->
            val row=rows.singleOrNull { it.parsed.start==event.startAt && it.parsed.end==event.endAt &&
                event.evidenceText.orEmpty().contains(it.date.text) } ?: return@map event
            event.copy(title=row.title,role=row.role,place=row.place ?: event.place,
                evidenceText=row.evidence,needsReview=event.needsReview || row.needsReview)
        }
    }

    private fun pureDate(text:String,today:LocalDate):KoreanDateParser.Found? {
        val dates=KoreanDateParser.parseAll(text,today)
        val parsed=dates.singleOrNull()?.takeIf { it.start!=null } ?: return null
        var rest=text
        parsed.matchedRanges.sortedByDescending { it.first }.forEach { rest=rest.removeRange(it) }
        rest=rest.replace(Regex("[（(\\[][월화수목금토일](?:요일)?[）)\\]]"),"")
            .replace(Regex("오전|오후|아침|저녁|시|분|일|까지"),"")
            .replace(Regex("[0-9\\s.,:/~〜–—()-]"),"")
        return parsed.takeIf { rest.isEmpty() }
    }
}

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

internal object DivisionScheduleRows {
    private val divisionHeaders=setOf("부문","참가부문","경연부문")
    private val dateHeaders=setOf("본선일","본선일자","결선일","경연일","경연일자","행사일","일정","일시","날짜")
    private val genericNames=setOf("본선","본선일","결선","행사","일시","일정","날짜","경연")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val changes=mutableMapOf<ExtractedEvent,MutableList<ExtractedEvent>>()
        val names=source.lines.filter { it.width>0 && it.height>0 && it.text.trim() in divisionHeaders }
        val dates=source.lines.filter { it.width>0 && it.height>0 && it.text.trim() in dateHeaders }
        for(nameHeader in names)for(dateHeader in dates) {
            if(abs(nameHeader.top-dateHeader.top)>minOf(nameHeader.height,dateHeader.height)*.6 ||
                nameHeader.left<=dateHeader.left+dateHeader.width ||
                nameHeader.left-dateHeader.left-dateHeader.width>maxOf(nameHeader.height,dateHeader.height)*6)continue
            val rows=source.lines.mapNotNull { line ->
                if(line.width<=0 || line.height<=0 || line.top<=dateHeader.top+dateHeader.height ||
                    line.top-dateHeader.top>dateHeader.height*12 || abs(line.left-dateHeader.left)>dateHeader.height)return@mapNotNull null
                val parsed=KoreanDateParser.parse(line.text,today)
                val day=parsed.start?.toLocalDate() ?: return@mapNotNull null
                if(parsed.end!=null || parsed.matchedRanges.size!=1 || ActivityExtractor.hasTime(line.text))return@mapNotNull null
                if(line.text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）월화수목금토일요일]"),"").isNotEmpty())return@mapNotNull null
                val name=source.lines.singleOrNull { label -> label.width>0 && label.height>0 &&
                    abs(label.left-nameHeader.left)<=nameHeader.height*.7 &&
                    abs(label.top+label.height/2.0-line.top-line.height/2.0)<=maxOf(label.height,line.height)*.8 &&
                    label.text.trim().matches(Regex("[가-힣A-Za-z][가-힣A-Za-z ·/-]{1,19}")) }
                    ?: return@mapNotNull null
                Triple(line,name,day)
            }
            if(rows.size<2 || rows.map { it.second.text }.distinct().size<2)continue
            val phase=dateHeader.text.trim().removeSuffix("일자").removeSuffix("일")
            for(event in events) {
                if(event.role!=ScheduleRole.EVENT || event.title !in genericNames || event.timeSpecified==true || event.startAt==null ||
                    (event.endAt!=null && event.endAt?.toLocalDate()!=event.startAt?.toLocalDate()))continue
                val existingPhase=event.title.orEmpty().removeSuffix("일")
                if(existingPhase in setOf("본선","결선","경연") && existingPhase!=phase)continue
                val matches=rows.filter { it.third==event.startAt?.toLocalDate() }
                if(matches.size>1) { changes.getOrPut(event){mutableListOf()}+=event.copy(needsReview=true);continue }
                val (dateLine,label,_)=matches.singleOrNull() ?: continue
                val name=label.text.trim().removeSuffix("부문")+"부문"
                changes.getOrPut(event){mutableListOf()}+=event.copy(title="$name $phase",evidenceText=listOf(event.evidenceText.orEmpty(),
                    "${dateHeader.text} ${dateLine.text}","$name $phase ${dateLine.text}").filter(String::isNotBlank).distinct().joinToString("\n"),
                    needsReview=event.needsReview || dateLine.requiresReview || label.requiresReview || nameHeader.requiresReview || dateHeader.requiresReview)
            }
        }
        return events.map { event ->
            val options=changes[event].orEmpty()
            if(options.isEmpty())event else if(options.map { it.title }.distinct().size!=1)event.copy(needsReview=true)
            else options.first().copy(needsReview=options.any { it.needsReview })
        }
    }
}

internal object CurriculumRows {
    private val section = Regex("커리큘럼|교육과정|강의계획")
    private val weekly = Regex("매주\\s*([월화수목금토일])(?:요일)?")
    private data class Row(val date: TextLine, val day: LocalDate, val body: TextLine, val phase: TextLine?)

    fun apply(source: RecognizedText, initial: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        val positioned = source.lines.filter { it.width > 0 && it.height > 0 }
        val dates = positioned.mapNotNull { line -> pureDay(line.text, today)?.let { line to it } }
        val output = initial.toMutableList()
        for (header in positioned.filter { section.matches(it.text.replace(Regex("[\\s:：]"), "")) }) {
            val first = dates.filter { (line, _) ->
                line.top >= header.top + header.height && line.top - header.top <= line.height * 6 &&
                    line.left >= header.left - line.height && line.left - header.left - header.width <= line.height * 4
            }.minByOrNull { it.first.top } ?: continue
            val column = dates.filter { (line, _) -> line.top >= first.first.top &&
                abs(line.left - first.first.left) <= maxOf(line.height, first.first.height) }
                .sortedBy { it.first.top }
            val contiguous = column.takeWhile { (line, _) ->
                positioned.none { other -> other !== header && section.matches(other.text.replace(" ", "")) &&
                    other.top in (header.top + header.height)..line.top && abs(other.left - header.left) <= line.height * 2 }
            }.let { rows ->
                val stop = rows.zipWithNext().indexOfFirst { (a, b) -> b.first.top - a.first.top > maxOf(a.first.height, b.first.height) * 4 }
                if (stop < 0) rows else rows.take(stop + 1)
            }
            if (contiguous.map { it.second }.distinct().size < 3) continue
            val rows = contiguous.mapNotNull { (date, day) ->
                val body = positioned.filter { line -> line !== date &&
                    line.left >= date.left + date.width - date.height * .15 &&
                    line.left - date.left - date.width <= date.height * 3 && sameRow(line, date) &&
                    cleanBody(line.text, today).count(Char::isLetter) >= 2 && !ScheduleSemantics.nonEvent(line.text)
                }.minByOrNull { it.left } ?: return@mapNotNull null
                val phase = positioned.filter { line ->
                    line.left >= header.left - date.height && line.left + line.width <= date.left + date.height * .2 &&
                        date.left - line.left - line.width <= date.height * 4 && sameRow(line, date) &&
                        KoreanDateParser.mentionedDates(line.text, today).isEmpty() && ScheduleSemantics.heading(line.text)
                }.maxByOrNull { it.left + it.width }
                Row(date, day, body, phase)
            }

            if (rows.size != contiguous.size || rows.map { it.day }.distinct().size != rows.size) continue

            if (rows.any { row -> positioned.any { line -> line !== row.date && line !== row.body &&
                KoreanDateParser.mentionedDates(line.text, today) == setOf(row.day) &&
                !(sameRow(line, row.date) && line.left >= row.date.left) }
            }) continue
            val common = commonTime(positioned, rows, today)
            val weekdays = common?.let { weekly.find(it.text)?.groupValues?.get(1)?.singleOrNull() }
            val replacements = rows.map { row ->
                val body = cleanBody(row.body.text, today)
                val title = row.phase?.text?.trim() ?: body
                val role = when {
                    Regex("발표회|시상|수료식").containsMatchIn(title) -> ScheduleRole.EVENT
                    row.phase != null -> ScheduleSemantics.role(row.phase.text)
                    else -> ScheduleRole.EDUCATION
                }
                val ownTime = ActivityExtractor.hasTime(row.body.text)
                val sharedTime = !ownTime && weekdays != null && row.day.dayOfWeek.value == "월화수목금토일".indexOf(weekdays) + 1
                val timeText = if (ownTime) body else if (sharedTime) common!!.text else ""
                val parsed = KoreanDateParser.parse("${row.day} $timeText", today)
                val evidence = listOfNotNull(header, row.phase, row.date, row.body, common?.takeIf { sharedTime })
                val previous = output.firstOrNull { it.startAt?.toLocalDate() == row.day &&
                    (it.endAt == null || it.endAt?.toLocalDate() == row.day) }
                (previous ?: ExtractedEvent()).copy(title = title, role = role,
                    startAt = parsed.start ?: row.day.atStartOfDay(), endAt = parsed.end,
                    timeSpecified = ownTime || sharedTime, source = ExtractedEvent.Source.REGEX,
                    evidenceText = evidence.joinToString("\n") { it.text }, dateInherited = false,
                    needsReview = previous?.needsReview == true || evidence.any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                        PrintedWeekdayGuard.conflicts(row.date.text, today))
            }
            val days = rows.map { it.day }.toSet()
            output.removeAll { it.startAt?.toLocalDate() in days &&
                (it.endAt == null || it.endAt?.toLocalDate() == it.startAt?.toLocalDate()) }
            output += replacements
        }
        return output
    }

    private fun commonTime(lines: List<TextLine>, rows: List<Row>, today: LocalDate): TextLine? {
        val first = rows.minOf { it.day }
        val last = rows.maxOf { it.day }
        val periods = lines.filter { line -> KoreanDateParser.parse(line.text, today).let {
            it.start?.toLocalDate() == first && it.end?.toLocalDate() == last
        } }
        if (periods.size != 1) return null
        val period = periods.single()
        return lines.filter { line -> weekly.containsMatchIn(line.text) && ActivityExtractor.hasTime(line.text) &&
            KoreanDateParser.mentionedDates(line.text, today).isEmpty() && !Regex("문의|상담|접수|업무").containsMatchIn(line.text) &&
            line.top >= period.top + period.height * .7 && line.top - period.top <= period.height * 2 &&
            minOf(line.left + line.width, period.left + period.width) > maxOf(line.left, period.left)
        }.singleOrNull()
    }

    private fun sameRow(a: TextLine, b: TextLine) =
        abs(a.top + a.height / 2.0 - b.top - b.height / 2.0) <= minOf(a.height, b.height) * .65

    private fun pureDay(text: String, today: LocalDate): LocalDate? {
        val parsed = KoreanDateParser.parse(text, today)
        if (parsed.start == null || parsed.end != null || parsed.matchedRanges.size != 1 || ActivityExtractor.hasTime(text)) return null
        val rest = text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）\\[\\]월화수목금토일요일]"), "")
        return parsed.start.toLocalDate().takeIf { rest.isEmpty() }
    }

    private fun cleanBody(text: String, today: LocalDate): String {
        var body = text
        KoreanDateParser.parse(text, today).matchedRanges.sortedByDescending { it.first }.forEach { body = body.removeRange(it) }
        return body.replace(Regex("[（(][월화수목금토일](?:요일)?[）)]"), "")
            .replace(Regex("\\s+"), " ").trim(' ', '.', '-', '·', ':', '：')
    }
}

internal object DatedTimeTable {
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val lines=source.lines
        val dateHeader=lines.filter { it.text.trim() in setOf("일정","날짜","교육일정") }
        for(header in dateHeader) {
            val timeHeader=lines.singleOrNull { it.text.trim()=="시간" && it.left>header.left &&
                abs(it.top-header.top)<=maxOf(it.height,header.height) } ?: continue
            val kindHeader=lines.singleOrNull { it.text.trim()=="구분" && it.left<header.left &&
                abs(it.top-header.top)<=maxOf(it.height,header.height) } ?: continue
            val rows=source.tableCells.mapNotNull { cell ->
                if(cell.top<=header.top || header.left+header.width/2 !in cell.left until cell.left+cell.width)return@mapNotNull null
                val dates=lines.filter(cell::contains).filter { KoreanDateParser.mentionedDates(it.text,today).size==1 }
                if(dates.size==1)cell to dates.single() else null
            }.distinctBy { it.first.top }
            if(rows.size<2)continue
            val typeLines=lines.filter { it.top>=rows.minOf { row -> row.first.top } &&
                it.top<rows.maxOf { row -> row.first.top+row.first.height } &&
                abs(it.left+it.width/2.0-kindHeader.left-kindHeader.width/2.0)<=kindHeader.height &&
                it.text.trim().matches(Regex("OT|교육|오리엔테이션",RegexOption.IGNORE_CASE)) }
            if(typeLines.isEmpty())continue
            val added=rows.flatMap { (cell,anchor) ->
                val day=KoreanDateParser.mentionedDates(anchor.text,today).single()
                val kind=typeLines.firstOrNull { it.top+it.height/2 in cell.top until cell.top+cell.height }?.text
                    ?: typeLines.singleOrNull { it.text.trim()=="교육" }?.text ?: return@flatMap emptyList()
                val clocks=lines.filter { line -> line.top+line.height/2 in cell.top until cell.top+cell.height &&
                    abs(line.left+line.width/2.0-timeHeader.left-timeHeader.width/2.0)<=timeHeader.height*1.5 &&
                    KoreanDateParser.mentionedDates(line.text,today).isEmpty() &&
                    Regex("^[\\s0-9:시분오전후~〜–—-]+$").matches(line.text) }
                val chooseTime=clocks.size>1 && lines.any { line ->
                    line.top+line.height/2 in cell.top until cell.top+cell.height && line.left>timeHeader.left &&
                        Regex("(?:1|한)\\s*개\\s*선택|오후.*저녁.*중").containsMatchIn(line.text) }
                clocks.mapNotNull { clock ->
                    val found=KoreanDateParser.parse("$day ${clock.text}",today)
                    if(found.start==null || found.end==null || !ActivityExtractor.hasTime(clock.text))return@mapNotNull null
                    ExtractedEvent(title=kind.trim(),startAt=found.start,endAt=found.end,role=ScheduleRole.EDUCATION,
                        timeSpecified=true,source=ExtractedEvent.Source.REGEX,dateInherited=true,
                        evidenceText=kind+"\n"+anchor.text+"\n"+clock.text,
                        needsReview=chooseTime || anchor.requiresReview || clock.requiresReview)
                }
            }
            if(added.size<2)continue
            val days=added.mapNotNull { it.startAt?.toLocalDate() }.toSet()
            return events.filterNot { it.startAt?.toLocalDate() in days &&
                it.role in setOf(ScheduleRole.EVENT,ScheduleRole.UNKNOWN,ScheduleRole.EDUCATION) }+added
        }
        return events
    }
}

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

internal object ApplicationTrackExtractor {
    private val header=Regex("^(?:신청|접수|모집|응모)기간$")
    private data class Track(val name:TextLine,val date:TextLine,val period:KoreanDateParser.Found)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val tracks=(source.lines.filter { it.width>0 && header.matches(it.text.replace(" ","")) }.flatMap { heading ->
            val boundary=source.lines.filter { it.top>heading.top+heading.height &&
                abs(it.left-heading.left)<=heading.height && it.height>=heading.height*.95 &&
                it.text.any { c -> c in '가'..'힣' } && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                .minOfOrNull { it.top } ?: heading.top+heading.height*14
            val candidates=source.lines.filter { it.top>heading.top+heading.height && it.top<boundary &&
                abs(it.left-heading.left)<=heading.height*2 && KoreanDateParser.parse(it.text,today).end!=null }
                .mapNotNull { date ->
                    val name=source.lines.filter { it.top>heading.top+heading.height && it.top+it.height<=date.top &&
                        date.top-it.top-it.height<=date.height*1.4 && it.height<=heading.height*.9 &&
                        it.left>=date.left-date.height && it.left+it.width<=date.left+date.width+date.height &&
                        it.text.length in 2..32 && it.text.any(Char::isLetter) &&
                        KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                        ScheduleSemantics.role(it.text)==ScheduleRole.UNKNOWN &&
                        !Regex("주제|대상|방법|자격|문의|제출|가능|까지|선착순").containsMatchIn(it.text) }
                        .maxByOrNull { it.top } ?: return@mapNotNull null
                    Track(name,date,KoreanDateParser.parse(date.text,today))
                }
            candidates.takeIf { it.size>=2 && it.map { row -> row.name.text }.distinct().size==it.size }.orEmpty()
        }+inlineTracks(source,today)).distinctBy { it.date.left to it.date.top }
        if(tracks.isEmpty())return events
        return events.map { event ->
            val track=tracks.singleOrNull { event.evidenceText.orEmpty().contains(it.date.text) &&
                event.startAt==it.period.start && event.endAt==it.period.end } ?: return@map event
            event.copy(title=track.name.text,role=ScheduleRole.APPLICATION,
                evidenceText=track.name.text+"\n"+track.date.text,
                needsReview=event.needsReview || track.name.requiresReview || track.date.requiresReview)
        }
    }

    private fun inlineTracks(source:RecognizedText,today:LocalDate):List<Track> {
        val headings=source.lines.filter { it.width>0 && it.text.replace(" ","").contains("접수일정") }
        if(headings.isEmpty())return emptyList()
        val names=source.lines.filter { it.width>0 && Regex("^[①-⑳©ⓒ]").containsMatchIn(it.text.trim()) }
        fun key(text:String)=text.replace(Regex("[\\s①-⑳©ⓒ]"),"")
        val tracks=source.lines.mapNotNull { row ->
            val period=KoreanDateParser.parse(row.text,today)
            if(period.start==null || period.end==null || period.matchedRanges.size!=2)return@mapNotNull null
            val suffix=row.text.substring(period.matchedRanges.last().last+1)
                .replace(Regex("^[.\\s]*(?:\\([월화수목금토일](?:요일)?\\))?[.\\s]*"),"").trim()
            if(suffix.length !in 3..32 || !suffix.any { it in '가'..'힣' } || ScheduleSemantics.role(suffix)!=ScheduleRole.UNKNOWN)return@mapNotNull null
            if(headings.none { it.top<row.top && row.top-it.top<maxOf(it.height,row.height)*25 &&
                    it.left>=row.left-row.height && it.left<row.left+row.width+row.height*6 })return@mapNotNull null
            val normalized=key(suffix)
            val printed=names.filter { it.left+it.width<row.left && abs(it.top-row.top)<row.height*6 &&
                key(it.text).let { name -> name.length==normalized.length && name.zip(normalized).count { (a,b)->a!=b }<=1 } }
                .singleOrNull() ?: return@mapNotNull null

            if(key(printed.text)!=normalized && normalized.length<6)return@mapNotNull null
            Track(printed.copy(text=printed.text.replace(Regex("^[①-⑳©ⓒ]\\s*"),"")),row,period)
        }
        return tracks.filter { row -> tracks.count { abs(it.date.left-row.date.left)<=maxOf(it.date.height,row.date.height)*2 }>=2 }
    }
}

internal object NumberedCourseSchedule {
    private val ordinal=Regex("^(\\d{1,2})회$")
    private val clockRange=Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private data class Row(val number:Int,val label:TextLine,val date:TextLine,val day:LocalDate)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val lines=source.lines
        for(header in lines.filter { it.text.trim()=="회차" && it.width>0 }) {
            val dateHeader=lines.singleOrNull { it.text.trim() in setOf("일시","일정","날짜") &&
                it.left>header.left && abs(center(it)-center(header))<=maxOf(it.height,header.height) } ?: continue
            val rows=lines.mapNotNull { label ->
                val number=ordinal.matchEntire(label.text.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                if(label.top<=header.top || abs(label.left+label.width/2.0-header.left-header.width/2.0)>header.height*2)return@mapNotNull null
                val date=lines.singleOrNull { d ->
                    abs(d.left+d.width/2.0-dateHeader.left-dateHeader.width/2.0)<=dateHeader.height*2 &&
                        abs(center(d)-center(label))<=maxOf(d.height,label.height)*.7 &&
                        KoreanDateParser.mentionedDates(d.text,today).size==1 && !ActivityExtractor.hasTime(d.text) }
                    ?: return@mapNotNull null
                Row(number,label,date,KoreanDateParser.mentionedDates(date.text,today).single())
            }.sortedBy { it.number }
            if(rows.size<3 || rows.map { it.number }!=(1..rows.size).toList() || rows.map { it.day }.distinct().size!=rows.size)continue
            val common=lines.filter { line ->
                val found=KoreanDateParser.parse(line.text,today)
                KoreanDateParser.mentionedDates(line.text,today).size==2 &&
                    found.start?.toLocalDate()==rows.minOf { it.day } && found.end?.toLocalDate()==rows.maxOf { it.day } &&
                    clockRange.containsMatchIn(line.text) &&
                    (line.text.contains("교육기간") || lines.any { label ->
                        label.text.replace(" ","") in setOf("교육기간","강의기간","교육일정") &&
                            label.left<line.left && line.left-label.left-label.width<=label.height*4 &&
                            abs(center(label)-center(line))<=maxOf(label.height,line.height) })
            }.singleOrNull() ?: continue
            val count=Regex("(?:총\\s*|/\\s*)(\\d{1,3})\\s*회").find(common.text)?.groupValues?.get(1)?.toIntOrNull()
            if(count!=null && count!=rows.size)continue
            val period=KoreanDateParser.parse(common.text,today)
            val clock=clockRange.find(common.text.substring(period.matchedRanges.last().last+1))?.value ?: continue
            val template=events.firstOrNull { it.role==ScheduleRole.EDUCATION &&
                it.startAt?.toLocalDate()==rows.first().day } ?: ExtractedEvent()
            val added=rows.map { row ->
                val time=KoreanDateParser.parse("${row.day} $clock",today)
                template.copy(title=row.label.text.trim(),role=ScheduleRole.EDUCATION,startAt=time.start,endAt=time.end,
                    source=ExtractedEvent.Source.REGEX,timeSpecified=true,dateInherited=true,
                    evidenceText="${row.label.text}\n${row.date.text}\n${common.text}",
                    needsReview=row.label.requiresReview || row.date.requiresReview || common.requiresReview ||
                        PrintedWeekdayGuard.conflicts(row.date.text,today))
            }
            val days=rows.map { it.day }.toSet()
            return events.filterNot { event ->
                event.role in setOf(ScheduleRole.UNKNOWN,ScheduleRole.EVENT,ScheduleRole.EDUCATION) &&
                    ((event.timeSpecified!=true && event.endAt==null && event.startAt?.toLocalDate() in days) ||
                        (event.role==ScheduleRole.EDUCATION && event.startAt?.toLocalDate()==period.start?.toLocalDate() &&
                            event.endAt?.toLocalDate()==period.end?.toLocalDate()))
            }+added
        }
        return events
    }
    private fun center(line:TextLine)=line.top+line.height/2.0
}
