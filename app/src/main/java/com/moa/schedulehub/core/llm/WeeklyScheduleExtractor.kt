package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** 양 끝 날짜와 요일이 명시된 반복 일정. 격주는 시작 요일과 횟수도 맞아야 펼친다. */
internal object WeeklyScheduleExtractor {
    private val weekly=Regex("(?:매주|각\\s*주차별|(?:매월\\s*)?격주|2\\s*주(?:마다|간격(?:으로)?))\\s*[（(]?\\s*([월화수목금토일](?:\\s*[,·/]\\s*[월화수목금토일])*)\\s*(?:요일)?[）)]?")
    fun hasRecurrence(text:String)=weekly.containsMatchIn(text)
    fun apply(source:RecognizedText,initial:List<ExtractedEvent>,today:LocalDate,
              seriesPlans:List<ScheduleSeriesPlan> = ScheduleSeriesPlan.build(source,today)):List<ExtractedEvent> {
        val output=initial.toMutableList()
        for(anchor in source.lines) {
            if(seriesPlans.any { it.ownsPeriod(anchor) })continue
            val periodText=WeeklyExceptionClauses.periodText(anchor.text)
            val period=KoreanDateParser.parse(periodText,today)
            val start=period.start?.toLocalDate() ?: continue
            val end=period.end?.toLocalDate() ?: continue
            if(KoreanDateParser.mentionedDates(periodText,today).size!=2 || ChronoUnit.DAYS.between(start,end) !in 1..366)continue
            val recurrenceLine=if(weekly.containsMatchIn(anchor.text))anchor else source.lines.filter { candidate ->
                weekly.containsMatchIn(candidate.text) && KoreanDateParser.mentionedDates(candidate.text,today).isEmpty() &&
                    nearbyRecurrence(anchor,candidate) && source.lines.none { other -> other!==anchor &&
                        KoreanDateParser.mentionedDates(other.text,today).size>=2 && nearbyRecurrence(other,candidate) }
            }.singleOrNull() ?: continue
            val recurrence=weekly.find(recurrenceLine.text) ?: continue
            val originals=output.filter { it.startAt?.toLocalDate()==start && it.endAt?.toLocalDate()==end }
            if(originals.any { it.role in setOf(ScheduleRole.APPLICATION,ScheduleRole.SUBMISSION) })continue
            // 날짜를 나열한 상세표가 있으면 요일 문구만으로 빈 주차를 채우지 않는다.
            // 공휴일이나 보강으로 바뀐 날짜는 상세표가 우선이며, 기존 일정/원문은 그대로 둔다.
            if(hasDatedCurriculum(source,start,end,today))continue
            val weekdays=recurrence.groupValues[1].filter { it in "월화수목금토일" }.map { "월화수목금토일".indexOf(it)+1 }.toSet()
            val biweekly=Regex("격주|2\\s*주").containsMatchIn(recurrence.value)
            // 범위 첫날이 활동 요일이 아니면 어느 주부터인지 알 수 없다.
            if(biweekly && (weekdays.size!=1 || start.dayOfWeek.value !in weekdays)) {
                output.replaceAll { if(it in originals)it.copy(needsReview=true)else it }
                continue
            }
            // 같은 일정 칸에 적힌 휴강일만 뺀다. 다른 수업이나 문의 운영일은 섞지 않는다.
            val exceptions=source.lines.filter { line ->
                Regex("휴강|휴무|쉬는\\s*날").containsMatchIn(line.text) &&
                    (line===anchor || line===recurrenceLine || (line.top>=anchor.top &&
                        line.top-anchor.top<=maxOf(anchor.height,line.height)*5 && overlap(line,anchor)))
            }
            if(exceptions.any { WeeklyExceptionClauses.excludedDates(it.text,today).isEmpty() }) {
                output.replaceAll { if(it in originals)it.copy(needsReview=true)else it }
                continue
            }
            val excluded=exceptions.flatMap { WeeklyExceptionClauses.excludedDates(it.text,today) }.toSet()
            val days=generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }
                .filter { it.dayOfWeek.value in weekdays && it !in excluded &&
                    (!biweekly || ChronoUnit.DAYS.between(start,it)%14==0L) }.toList()
            if(days.isEmpty() || days.size>104)continue
            val nearby=if(anchor.width>0)source.lines.filter { it!==anchor && abs(it.top-anchor.top)<=anchor.height*1.5 &&
                it.left+it.width<=anchor.left && anchor.left-it.left-it.width<=anchor.height*4 }else emptyList()
            val counts=(nearby.mapNotNull { Regex("^(\\d{1,3})회(?:기)?$").matchEntire(it.text.trim())?.groupValues?.get(1)?.toIntOrNull() }+
                listOf(anchor,recurrenceLine).flatMap { line -> Regex("(?:총|[（(])\\s*(\\d{1,3})\\s*회(?:기)?").findAll(line.text)
                    .mapNotNull { it.groupValues[1].toIntOrNull() }.toList() }).distinct()
            val count=counts.singleOrNull()
            if(counts.size>1 || (biweekly && count==null) || (count!=null && count!=days.size)) {
                output.replaceAll { if(it in originals)it.copy(needsReview=true)else it }
                continue
            }
            val time=if(ActivityExtractor.hasTime(anchor.text))anchor else if(ActivityExtractor.hasTime(recurrenceLine.text))recurrenceLine else if(anchor.width>0)source.lines.filter { line ->
                line.top>=anchor.top+anchor.height*.5 && line.top-anchor.top<=anchor.height*2 &&
                    overlap(line,anchor) && ActivityExtractor.hasTime(line.text) &&
                    KoreanDateParser.mentionedDates(line.text,today).isEmpty() &&
                    Regex("^(?:시간[:：]?)?\\s*(?:오전|오후)?\\s*\\d").containsMatchIn(line.text)
            }.minByOrNull { it.top } else null
            val labels=if(anchor.width>0)source.lines.filter { line -> line!==anchor &&
                line.left+line.width<=anchor.left && anchor.left-line.left-line.width<anchor.height*15 &&
                abs(line.top+line.height/2-anchor.top-anchor.height/2)<=maxOf(line.height,anchor.height)*1.25 &&
                line.text.any(Char::isLetter) && !line.text.matches(Regex("\\s*\\d+\\s*(?:회|명|차)\\s*")) &&
                !ActivityExtractor.hasTime(line.text) && KoreanDateParser.mentionedDates(line.text,today).isEmpty()
            } else emptyList()
            val seed=labels.maxByOrNull { it.left+it.width }
            // 모집개요 표의 '최종선정 / 교육기간 / 교육장소'를 한 수업 이름으로 합치지 않는다.
            val rowHeading=labels.filter { ScheduleSemantics.heading(it.text) &&
                abs(it.top+it.height/2.0-anchor.top-anchor.height/2.0)<=minOf(it.height,anchor.height)*.6 }.singleOrNull()
            val titleLines=if(rowHeading!=null)listOf(rowHeading)else if(seed==null)emptyList()else labels.filter { overlap(it,seed) }.sortedBy { it.top }
            val ownPhase=NamedScheduleTimes.phase(anchor.text,today).takeIf { it.length in 2..30 && ScheduleSemantics.heading(it) }
            val title=ownPhase ?: titleLines.joinToString(" ") { it.text }.ifBlank {
                val prefix=anchor.text.take(period.matchedRanges.firstOrNull()?.first ?: 0).trim(' ',':','：')
                prefix.ifBlank { originals.firstOrNull()?.title.orEmpty() }
            }
            if(title.isBlank() || title=="매주")continue
            // 활동 혜택의 '교육 제공'보다 해당 행에 적힌 활동/교육 표제가 우선이다.
            val localRole=ScheduleSemantics.role(listOfNotNull(ownPhase,rowHeading?.text).joinToString(" "))
            val role=localRole.takeIf { it in setOf(ScheduleRole.EVENT,ScheduleRole.EDUCATION) }
                ?: if(Regex("강좌|강의|수강|학교|교육").containsMatchIn(source.text))ScheduleRole.EDUCATION else ScheduleRole.EVENT
            val replacements=days.map { day ->
                val timeText=time?.text?.let(WeeklyExceptionClauses::periodText)?.let { value ->
                    if(time===anchor)value.substring(period.matchedRanges.last().last+1).replace(weekly,"")else value
                }.orEmpty()
                val parsed=KoreanDateParser.parse("$day $timeText",today)
                (originals.firstOrNull() ?: ExtractedEvent()).copy(title=title,startAt=parsed.start,endAt=parsed.end,
                    role=role,timeSpecified=ActivityExtractor.hasTime(timeText),source=ExtractedEvent.Source.REGEX,
                    dateInherited=true,evidenceText=(listOf(anchor.text,recurrenceLine.text)+listOfNotNull(time?.text)+titleLines.map { it.text }+exceptions.map { it.text }).distinct().joinToString("\n"),
                    needsReview=originals.any { it.needsReview } || anchor.requiresReview || recurrenceLine.requiresReview || time?.requiresReview==true || titleLines.any { it.requiresReview } || exceptions.any { it.requiresReview })
            }
            output.removeAll(originals.toSet())
            output.removeAll { event -> event.startAt?.toLocalDate() in excluded &&
                exceptions.any { event.evidenceText.orEmpty().contains(it.text) } }
            output+=replacements
        }
        return fillFirstMeetingTime(source,output,today)
    }
    private fun hasDatedCurriculum(source:RecognizedText,start:LocalDate,end:LocalDate,today:LocalDate):Boolean {
        val headings=source.lines.filter { it.text.replace(Regex("[\\s:：]"),"")
            .matches(Regex("커리큘럼|세부일정|상세일정|교육일정|교육과정")) }
        if(headings.isEmpty())return false
        val dated=source.lines.mapNotNull { line ->
            if(line.width<=0 || line.height<=0)return@mapNotNull null
            val found=KoreanDateParser.parse(line.text,today)
            if(found.start==null || found.matchedRanges.size!=1 || ActivityExtractor.hasTime(line.text))return@mapNotNull null
            val rest=line.text.removeRange(found.matchedRanges.single()).replace(Regex("[\\s.()（）\\[\\]월화수목금토일요일]"),"")
            val day=found.start.toLocalDate()
            if(rest.isNotEmpty() || day.isBefore(start) || day.isAfter(end))null else line to day
        }
        return dated.any { (first,day) -> day==start && headings.any { heading ->
            heading.top+heading.height<=first.top+first.height*.4 &&
                first.top-heading.top-heading.height<=first.height*5 &&
                heading.left<=first.left+first.width && first.left-heading.left-heading.width<=first.height*3
        } && dated.filter { (line,_) -> line.top>=first.top && abs(line.left-first.left)<=maxOf(line.height,first.height) }
            .map { it.second }.distinct().let { it.size>=3 && end in it } }
    }
    /** 바로 오른쪽 또는 같은 열의 다음 줄만 연결한다. 다른 수업의 요일을 가져오지 않는다. */
    private fun nearbyRecurrence(date:TextLine,recurrence:TextLine):Boolean {
        if(date.width<=0 || recurrence.width<=0)return false
        val h=maxOf(date.height,recurrence.height)
        val side=recurrence.left>=date.left+date.width-h*.15 && recurrence.left-date.left-date.width<=h*2 &&
            abs(recurrence.top+recurrence.height/2.0-date.top-date.height/2.0)<=h*.75
        val below=recurrence.top>=date.top+date.height*.7 && recurrence.top-date.top-date.height<=h && overlap(date,recurrence)
        return side || below
    }
    /** 시작 날짜 하나와 공통 주간 시각이 명시된 첫 모임. 이후 회차는 만들지 않는다. */
    private fun fillFirstMeetingTime(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val common=source.lines.filter { weekly.containsMatchIn(it.text) && ActivityExtractor.hasTime(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).isEmpty() && !Regex("문의|업무|상담").containsMatchIn(it.text) }
        if(common.size!=1)return events
        val line=common.single()
        val weekdays=weekly.find(line.text)!!.groupValues[1].filter { it in "월화수목금토일" }
            .map { "월화수목금토일".indexOf(it)+1 }.toSet()
        return events.map { event ->
            val day=event.startAt?.toLocalDate()
            if(event.role!=ScheduleRole.EVENT || event.timeSpecified==true || day==null || event.endAt!=null ||
                day.dayOfWeek.value !in weekdays || !Regex("첫\\s*모임").containsMatchIn(event.evidenceText.orEmpty()))event
            else {
                val found=KoreanDateParser.parse("$day ${line.text}",today)
                if(found.start==null)event else event.copy(startAt=found.start,endAt=found.end,timeSpecified=true,
                    evidenceText=event.evidenceText+"\n"+line.text,needsReview=event.needsReview || line.requiresReview)
            }
        }
    }
    private fun overlap(a:TextLine,b:TextLine)=
        minOf(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)>=minOf(a.width,b.width)*.45
}
