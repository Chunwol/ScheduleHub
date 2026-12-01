package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.ScheduleRole
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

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

            if(hasDatedCurriculum(source,start,end,today))continue
            val weekdays=recurrence.groupValues[1].filter { it in "월화수목금토일" }.map { "월화수목금토일".indexOf(it)+1 }.toSet()
            val biweekly=Regex("격주|2\\s*주").containsMatchIn(recurrence.value)

            if(biweekly && (weekdays.size!=1 || start.dayOfWeek.value !in weekdays)) {
                output.replaceAll { if(it in originals)it.copy(needsReview=true)else it }
                continue
            }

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

            val rowHeading=labels.filter { ScheduleSemantics.heading(it.text) &&
                abs(it.top+it.height/2.0-anchor.top-anchor.height/2.0)<=minOf(it.height,anchor.height)*.6 }.singleOrNull()
            val titleLines=if(rowHeading!=null)listOf(rowHeading)else if(seed==null)emptyList()else labels.filter { overlap(it,seed) }.sortedBy { it.top }
            val ownPhase=NamedScheduleTimes.phase(anchor.text,today).takeIf { it.length in 2..30 && ScheduleSemantics.heading(it) }
            val title=ownPhase ?: titleLines.joinToString(" ") { it.text }.ifBlank {
                val prefix=anchor.text.take(period.matchedRanges.firstOrNull()?.first ?: 0).trim(' ',':','：')
                prefix.ifBlank { originals.firstOrNull()?.title.orEmpty() }
            }
            if(title.isBlank() || title=="매주")continue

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

    private fun nearbyRecurrence(date:TextLine,recurrence:TextLine):Boolean {
        if(date.width<=0 || recurrence.width<=0)return false
        val h=maxOf(date.height,recurrence.height)
        val side=recurrence.left>=date.left+date.width-h*.15 && recurrence.left-date.left-date.width<=h*2 &&
            abs(recurrence.top+recurrence.height/2.0-date.top-date.height/2.0)<=h*.75
        val below=recurrence.top>=date.top+date.height*.7 && recurrence.top-date.top-date.height<=h && overlap(date,recurrence)
        return side || below
    }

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

internal object WeeklyExceptionClauses {
    private val parentheses=Regex("[（(][^()（）]*[）)]")
    private val holiday=Regex("휴강|휴무|쉬는\\s*날")
    fun periodText(text:String):String=parentheses.replace(text) { if(holiday.containsMatchIn(it.value))" "else it.value }
    fun excludedDates(text:String,today:LocalDate):Set<LocalDate> {
        val clauses=parentheses.findAll(text).filter { holiday.containsMatchIn(it.value) }.map { it.value }.toList()
        val remainder=periodText(text)

        val standalone=remainder.takeIf { holiday.containsMatchIn(it) && !Regex("매주|각\\s*주차별|격주|2\\s*주(?:마다|간격)").containsMatchIn(it) }
        return (clauses+listOfNotNull(standalone)).flatMap { KoreanDateParser.mentionedDates(it,today) }.toSet()
    }
}

internal data class ScheduleSeriesPlan(
    val rows: List<Row>,
    val period: TextLine,
    val periodHeading: TextLine,
    val clock: TextLine,
    val clockText: String,
    val weekdays: Set<Int>,
) {
    data class Row(val number: Int, val marker: TextLine, val date: TextLine,
                   val title: TextLine, val day: LocalDate, val ownedLines: List<TextLine>)

    fun ownsPeriod(line: TextLine) = line == period

    fun resolve(events: List<ExtractedEvent>, today: LocalDate): List<ExtractedEvent> {
        val first = rows.minOf { it.day }
        val last = rows.maxOf { it.day }
        val parents = events.filter { it.startAt?.toLocalDate() == first && it.endAt?.toLocalDate() == last &&
            it.role in setOf(ScheduleRole.EDUCATION, ScheduleRole.EVENT, ScheduleRole.UNKNOWN) &&
            it.evidenceText.orEmpty().contains(period.text) }

        fun owner(event: ExtractedEvent): Row? = rows.singleOrNull { row ->
            event.role in setOf(ScheduleRole.EDUCATION, ScheduleRole.EVENT, ScheduleRole.UNKNOWN) &&
                event.startAt?.toLocalDate() == row.day &&
                (event.endAt == null || event.endAt?.toLocalDate() == row.day) &&
                row.ownedLines.any { line -> line.text.length >= 3 && event.evidenceText.orEmpty().contains(line.text) }
        }
        val claimed = events.mapNotNull { event -> owner(event)?.let { it to event } }.groupBy({ it.first }, { it.second })
        val emitted = rows.map { row ->
            val previous = claimed[row].orEmpty()
            val useTime = weekdays.isEmpty() || row.day.dayOfWeek.value in weekdays
            val time = KoreanDateParser.parse("${row.day} ${if (useTime) clockText else ""}", today)
            val evidence = (listOf(row.marker, row.title, row.date, period, periodHeading) +
                listOfNotNull(clock.takeIf { useTime })).distinct()
            (previous.firstOrNull() ?: parents.firstOrNull() ?: ExtractedEvent()).copy(
                title = row.title.text.trim(), role = ScheduleRole.EDUCATION,
                startAt = time.start ?: row.day.atStartOfDay(), endAt = time.end,
                timeSpecified = useTime, source = ExtractedEvent.Source.REGEX, dateInherited = false,
                evidenceText = evidence.joinToString("\n") { it.text },
                needsReview = previous.any { it.needsReview } || evidence.any { it.requiresReview || ScheduleSemantics.unresolved(it.text) } ||
                    PrintedWeekdayGuard.conflicts(row.date.text, today))
        }
        val remaining = events.filterNot { it in parents || owner(it) != null }

        val parent = parents.firstOrNull()?.copy(title = periodHeading.text.trim(), role = ScheduleRole.EVENT,
            startAt = first.atStartOfDay(), endAt = last.atTime(23, 59), timeSpecified = false,
            evidenceText = "${periodHeading.text}\n${period.text}",
            needsReview = parents.any { it.needsReview } || period.requiresReview || periodHeading.requiresReview)
        return remaining + listOfNotNull(parent) + emitted
    }

    companion object {
        private val ordinal = Regex("^(\\d{1,2})회차$")
        private val clockRange = Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d\\s*[~〜–—-]\\s*(?:[01]?\\d|2[0-3]):[0-5]\\d")
        private val weekly = Regex("매주\\s*([월화수목금토일](?:\\s*[,·/]\\s*[월화수목금토일])*)\\s*(?:요일)?")

        fun build(source: RecognizedText, today: LocalDate): List<ScheduleSeriesPlan> {
            if (!Regex("교육|교실|강좌|수업|강의").containsMatchIn(source.text)) return emptyList()
            val lines = source.lines.filter { it.width > 0 && it.height > 0 }
            val markers = lines.mapNotNull { line -> ordinal.matchEntire(line.text.trim())?.groupValues?.get(1)?.toIntOrNull()?.let { line to it } }
            val dates = lines.mapNotNull { line -> pureDay(line.text, today)?.let { line to it } }
            val result = mutableListOf<ScheduleSeriesPlan>()
            for ((start, _) in markers.filter { it.second == 1 }) {

                val column = markers.filter { (line, _) -> line.top >= start.top && abs(line.left - start.left) <= start.height }
                    .sortedBy { it.first.top }.takeWhile { it.first === start || it.second != 1 }
                if (column.size < 3 || column.map { it.second } != (1..column.size).toList()) continue
                val rows = column.mapNotNull { (marker, number) ->
                    val date = dates.filter { (line, _) ->
                        line.top >= marker.top + marker.height * .7 && line.top - marker.top <= marker.height * 2 &&
                            abs(line.left - marker.left) <= marker.height * .5
                    }.singleOrNull() ?: return@mapNotNull null

                    val title = lines.filter { line -> line.left >= marker.left + marker.width &&
                        line.left - marker.left - marker.width <= marker.height * 3 &&
                        abs(center(line) - center(marker)) <= minOf(line.height, marker.height) * .6 &&
                        line.height >= marker.height * .55 && line.text.count(Char::isLetter) >= 2 &&
                        KoreanDateParser.mentionedDates(line.text, today).isEmpty() && !ActivityExtractor.hasTime(line.text)
                    }.minByOrNull { it.left } ?: return@mapNotNull null
                    val owned = lines.filter { line -> line.top >= marker.top - marker.height * .2 &&
                        line.top <= date.first.top + date.first.height * 2 &&
                        line.left >= marker.left - marker.height * .3 &&
                        line.left <= title.left + title.width }
                    Row(number, marker, date.first, title, date.second, owned)
                }
                if (rows.size != column.size || rows.map { it.day }.distinct().size != rows.size) continue

                if (rows.any { row -> lines.any { line -> line !in row.ownedLines &&
                        KoreanDateParser.mentionedDates(line.text, today) == setOf(row.day) }
                    }) continue
                val first = rows.minOf { it.day }
                val last = rows.maxOf { it.day }
                val periods = lines.filter { line -> KoreanDateParser.parse(line.text, today).let {
                    it.start?.toLocalDate() == first && it.end?.toLocalDate() == last
                } }
                if (periods.size != 1) continue
                val period = periods.single()
                val heading = lines.filter { line ->
                    line.text.replace(" ", "") in setOf("진행기간", "교육기간", "강의기간", "활동기간", "프로그램기간") &&
                        ((line.top + line.height <= period.top + period.height * .3 &&
                            period.top - line.top - line.height <= period.height * 2 && overlap(line, period)) ||
                            (line.left + line.width <= period.left && period.left - line.left - line.width <= period.height * 4 &&
                                abs(center(line) - center(period)) <= maxOf(line.height, period.height)))
                }.singleOrNull() ?: continue
                val clocks = (listOf(period) + lines.filter { line ->
                    line.top >= period.top + period.height * .7 && line.top - period.top <= period.height * 2 &&
                        overlap(line, period) && KoreanDateParser.mentionedDates(line.text, today).isEmpty()
                }).filter { clockRange.containsMatchIn(it.text) && !Regex("문의|상담|업무|접수").containsMatchIn(it.text) }
                if (clocks.size != 1) continue
                val clock = clocks.single()
                val count = Regex("(?<!\\d)(\\d{1,2})\\s*회(?:차)?").findAll(period.text + " " + clock.text)
                    .mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()
                if (count.size > 1 || (count.size == 1 && count.single() != rows.size)) continue
                val weekdays = weekly.find(period.text + " " + clock.text)?.groupValues?.get(1).orEmpty()
                    .filter { it in "월화수목금토일" }.map { "월화수목금토일".indexOf(it) + 1 }.toSet()
                result += ScheduleSeriesPlan(rows, period, heading, clock, clockRange.find(clock.text)!!.value, weekdays)
            }

            return result.filter { plan -> result.none { other -> other !== plan &&
                (other.period == plan.period || other.rows.any { row -> plan.rows.any { it.date == row.date } }) } }
        }

        private fun pureDay(text: String, today: LocalDate): LocalDate? {
            val parsed = KoreanDateParser.parse(text, today)
            if (parsed.start == null || parsed.end != null || parsed.matchedRanges.size != 1 || ActivityExtractor.hasTime(text)) return null
            val rest = text.removeRange(parsed.matchedRanges.single()).replace(Regex("[\\s.()（）\\[\\]월화수목금토일요일]"), "")
            return parsed.start.toLocalDate().takeIf { rest.isEmpty() }
        }
        private fun center(line: TextLine) = line.top + line.height / 2.0
        private fun overlap(a: TextLine, b: TextLine) =
            minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left) >= minOf(a.width, b.width) * .5
    }
}

internal object SeasonScheduleExtractor {
    private val season=Regex("시즌\\s*(\\d{1,2})(?!\\d)")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        if(!Regex("접수|응모|출품|공모").containsMatchIn(source.text))return events
        val rows=source.lines.mapNotNull { header ->
            val number=season.find(header.text)?.groupValues?.get(1) ?: return@mapNotNull null
            if(header.text.length>20)return@mapNotNull null
            val row=source.lines.filter { it!==header && it.left>=header.left+header.width-header.height*.3 &&
                it.left-header.left-header.width<=header.height*6 &&
                abs(it.top+it.height/2-header.top-header.height/2)<=minOf(header.height,it.height)*.8 &&
                KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }.minByOrNull { it.left }
                ?: return@mapNotNull null
            Triple(number,header,row)
        }.distinctBy { it.first }
        if(rows.size<2)return events
        val replacements=rows.mapNotNull { (number,header,row) ->
            var value=row.text
            var repaired=false

            if(KoreanDateParser.mentionedDates(value,today).size==1) {
                val damaged=Regex("(?<!\\d)(\\d{3,4})(?=\\s*[-~]\\s*\\d{1,2}[./])").find(value)
                if(damaged!=null) {
                    val candidates=source.lines.filter { it!==row }.flatMap { KoreanDateParser.mentionedDates(it.text,today) }
                        .distinct().filter { "${it.monthValue}${it.dayOfMonth}"==damaged.value }
                    if(candidates.size==1) {
                        val date=candidates.single()
                        value=value.replaceRange(damaged.range,"${date.monthValue}.${date.dayOfMonth}")
                        repaired=true
                    }
                }
            }
            val parsed=KoreanDateParser.parse(value,today)
            if(parsed.start==null || parsed.end==null)return@mapNotNull null
            val original=events.firstOrNull { it.evidenceText.orEmpty().contains(row.text) }
            val event=(original ?: ExtractedEvent()).copy(title="시즌${number}",startAt=parsed.start,endAt=parsed.end,
                role=ScheduleRole.APPLICATION,source=ExtractedEvent.Source.REGEX,timeSpecified=ActivityExtractor.hasTime(value),
                evidenceText="${header.text} ${row.text}",needsReview=repaired || header.requiresReview || row.requiresReview || ScheduleSemantics.unresolved(row.text))
            row to event
        }
        if(replacements.size<2)return events
        val first=replacements.minOf { it.second.startAt!! }
        val last=replacements.maxOf { it.second.endAt!! }
        return events.filterNot { old ->
            replacements.any { (row,_) -> old.evidenceText.orEmpty().contains(row.text) } ||
                (old.role==ScheduleRole.UNKNOWN && old.timeSpecified!=true && old.startAt==first && old.endAt==last)
        }+replacements.map { it.second }
    }
}

internal object OnsiteRegistrationExtractor {
    private val registration=Regex("도착\\s*(?:및|&)\\s*접수|현장\\s*(?:접수|등록)")
    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val main=events.singleOrNull { it.role==ScheduleRole.EVENT && it.timeSpecified==true && !it.dateInherited &&
            it.startAt!=null && it.endAt!=null && it.startAt?.toLocalDate()==it.endAt?.toLocalDate() } ?: return events
        val day=main.startAt!!.toLocalDate()
        val additions=source.lines.mapIndexedNotNull { index,line ->
            if(!Regex("행사\\s*당일").containsMatchIn(line.text) ||
                KoreanDateParser.mentionedDates(line.text,today).isNotEmpty())return@mapIndexedNotNull null
            val next=source.lines.getOrNull(index+1)?.takeIf { other -> registration.containsMatchIn(other.text) &&
                (line.width==0 || (other.top>=line.top && other.top-line.top<=line.height*1.5 &&
                    minOf(line.left+line.width,other.left+other.width)-maxOf(line.left,other.left)>=minOf(line.width,other.width)*.7)) }
            if(!registration.containsMatchIn(line.text) && next==null)return@mapIndexedNotNull null
            val original=KoreanDateParser.parse("$day ${line.text}",today)
            fun valid(value:KoreanDateParser.Found)=value.start!=null && value.end!=null &&
                value.end.isAfter(value.start) && !value.end.isAfter(main.endAt)
            val choice=if(valid(original))line.text to original else {

                line.alternatives.map { it to KoreanDateParser.parse("$day $it",today) }
                    .filter { (_,found) -> valid(found) && found.start==original.start && found.end==main.startAt }
                    .distinctBy { it.second.start to it.second.end }.singleOrNull()
            } ?: return@mapIndexedNotNull null
            val found=choice.second
            main.copy(title="현장 접수",startAt=found.start,endAt=found.end,dateInherited=true,
                evidenceText=listOf("$day ${choice.first}",next?.text).filterNotNull().joinToString("\n"),
                needsReview=main.needsReview || line.requiresReview || next?.requiresReview==true)
        }
        return events+additions.filter { a -> events.none { it.role==a.role && it.startAt==a.startAt && it.endAt==a.endAt } }
    }
}

internal object ExplicitPeriodMerger {
    fun apply(events:List<ExtractedEvent>):List<ExtractedEvent> {
        return events.groupBy { ScheduleSemantics.registrationTier(it.title.orEmpty()) }.values.flatMap {
            joinBoundaries(refinePrintedDeadline(corroborateBanner(corroborateEndOnlyBanner(it))))
        }
    }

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
