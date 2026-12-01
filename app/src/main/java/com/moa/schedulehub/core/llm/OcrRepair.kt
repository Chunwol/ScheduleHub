package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

internal object NumericEvidenceRepair {
    private val parentheses=Regex("\\([^)]*\\)")
    private fun bare(text: String)=text.replace(parentheses,"").trim()
    private fun digits(text: String)=bare(text).filter(Char::isDigit)
    fun repair(line: TextLine,today: LocalDate): TextLine {
        DecorativeDateRepair.repair(line,today)?.let { return it }
        EnglishNumericDateRepair.repair(line,today)?.let { return it }
        val numeric=line.numericReading?.let { value ->

            if(bare(value).matches(Regex("[\\d\\s.,~〜–—/\\-]+")))value.replace(',','.')else value
        } ?: return line
        if(line.numericConfidence<.82f || ':' in line.text)return line
        corroboratedDate(line,numeric,today)?.let { return it }

        if(!bare(line.text).matches(Regex("['‘’\\dOIlo\\s.,~〜–—/\\-]+")))return line
        if(!bare(numeric).matches(Regex("['‘’\\d\\s.,~〜–—/\\-]+")))return line
        val dates=KoreanDateParser.mentionedDates(bare(numeric),today)
        if(dates.isEmpty())return line
        val readings=(listOf(line.text)+line.alternatives).distinct()
        val currentDates=KoreanDateParser.mentionedDates(line.text,today)
        if(currentDates.isNotEmpty() && currentDates!=dates) {

            val confusableSupport=readings.any { reading ->
                val prefix=Regex("^[‘’'\\s]*[0-9OIlo.\\s/~-]+").find(reading)?.value.orEmpty()
                prefix.any { it in "OIlo" } && KoreanDateParser.mentionedDates(prefix
                    .replace('O','0').replace('o','0').replace('I','1').replace('l','1'),today)==dates
            }
            if(confusableSupport)return line.copy(text=bare(numeric).trim()+
                (if(Regex("[~〜–—-]\\s*$").containsMatchIn(line.text))" ~"else ""),requiresReview=false)

            val independentSupport=readings.count { it!=numeric && KoreanDateParser.mentionedDates(it,today)==currentDates }
            return if(independentSupport>=2)line else line.copy(requiresReview=true)
        }
        val support=readings.firstOrNull { KoreanDateParser.mentionedDates(it,today)==dates }
        if(support!=null)return line.copy(text=support,requiresReview=false,alternatives=(readings+numeric).distinct())

        val weekday=Regex("\\(([월화수목금토일])\\)").find(line.text)?.groupValues?.get(1)
        if(dates.size==1 && weekday!=null && dates.single().dayOfWeek.value=="월화수목금토일".indexOf(weekday)+1 &&
            readings.any { digits(it)==digits(numeric) }) {
            return line.copy(text=bare(numeric)+"($weekday)",requiresReview=false,alternatives=(readings+numeric).distinct())
        }
        return line
    }

    private fun corroboratedDate(line:TextLine,numeric:String,today:LocalDate):TextLine? {
        if(line.confidence<=0f || line.confidence>=.9f || line.numericConfidence<.95f)return null
        val date=Regex("^\\s*(?:20\\d{2}[./]\\s*)?\\d{1,2}[.,/]\\s*\\d{1,2}\\.?")
        val original=date.find(line.text) ?: return null
        if(!line.text.substring(original.range.last+1).matches(Regex("\\s*(?:\\([월화수목금토일]\\))?\\s*(?:예정)?\\s*")))return null
        if(!bare(numeric).matches(Regex("[\\d\\s.,/]+")))return null
        val target=KoreanDateParser.mentionedDates(bare(numeric),today).singleOrNull() ?: return null
        val current=KoreanDateParser.mentionedDates(line.text,today).singleOrNull() ?: return null
        if(current==target)return null
        val alternatives=line.alternatives.filter { it!=line.text && it!=numeric }
        val alternativeDates=alternatives.flatMap { reading ->

            val value=if(bare(reading).matches(Regex("[\\d\\s.,/]+")))reading.replace(',','.')else reading
            KoreanDateParser.mentionedDates(value,today)
        }.toSet()
        if(alternativeDates!=setOf(target))return null
        val weekday=Regex("\\(([월화수목금토일])\\)").find(line.text)?.groupValues?.get(1) ?: return null
        if(target.dayOfWeek.value!="월화수목금토일".indexOf(weekday)+1)return null
        val replacement=bare(numeric).trim().trimEnd('.')
        return line.copy(text=line.text.replaceRange(original.range,replacement),
            alternatives=(listOf(line.text)+line.alternatives+numeric).distinct(),requiresReview=false)
    }
}

internal object EnglishNumericDateRepair {
    fun repair(line:TextLine,today:LocalDate):TextLine? {
        val numeric=line.numericReading ?: return null
        if(line.numericConfidence<.95f || !Regex("MON|TUE|WED|THU|FRI|SAT|SUN",RegexOption.IGNORE_CASE).containsMatchIn(line.text))return null
        val shape=Regex("(?i)^[\\s~〜–—-]*(?:\\d{1,2}[./][O0-9]{1,2}|(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|SEPT|OCT|NOV|DEC)\\.?\\s*[O0-9]{1,2}(?:ST|ND|RD|TH)?)[. ()A-Z,0-9]*$")
        if(!shape.matches(line.text) || !shape.matches(numeric))return null
        val dates=KoreanDateParser.mentionedDates(numeric,today)
        if(dates.size!=1)return null
        val support=(line.alternatives+line.text).any { reading ->
            val repaired=reading.replace(Regex("(?<=\\d)[Oo](?=[.\\s)]|(?:ST|ND|RD|TH))",RegexOption.IGNORE_CASE),"0")
            repaired!=reading && KoreanDateParser.mentionedDates(repaired,today)==dates
        }
        if(!support)return null

        return line.copy(text=numeric,alternatives=(line.alternatives+line.text+numeric).distinct())
    }
}

internal object DecorativeDateRepair {
    private val period=Regex("^\\s*(\\d{1,2})[.,/]\\s*(\\d{1,2})(?:[08Oo@])?\\s*[~〜–—-]\\s*(\\d{1,2})[.,/]\\s*(\\d{1,2})(?:[08Oo@])?\\s*$")
    fun repair(line:TextLine,today:LocalDate):TextLine? {
        if(line.numericConfidence<.90f || !period.matches(line.text))return null
        val numericReading=line.numericReading ?: return null
        if(KoreanDateParser.mentionedDates(line.text,today).isNotEmpty())return null
        fun candidate(text:String):String? {
            val m=period.matchEntire(text) ?: return null
            val value="${m.groupValues[1]}.${m.groupValues[2]}~${m.groupValues[3]}.${m.groupValues[4]}"
            val result=KoreanDateParser.parse(value,today)
            if(result.start==null || result.end==null || KoreanDateParser.mentionedDates(value,today).size!=2)return null
            return value
        }
        val numeric=candidate(numericReading) ?: return null
        val numericDates=KoreanDateParser.mentionedDates(numeric,today)
        val support=line.alternatives.filter { it!=numericReading && it!=line.text }
            .mapNotNull(::candidate).any { KoreanDateParser.mentionedDates(it,today)==numericDates }
        return if(support)line.copy(text=numeric,requiresReview=false,
            alternatives=(line.alternatives+line.text+numericReading).distinct())else null
    }
}

internal object ClockEvidenceRepair {
    private val prefix = Regex("^[\\s.,:：]*(?:[（(][월화수목금토일]?(?:요일)?[）)]\\s*)?")
    private val clock = Regex("^(\\d{1,2})(?:\\s*(시[|ㅣ]?|1[|ㅣ]|[Jj][1lI]|[nM][|lI]|[)）])\\s*(?:(\\d{1,2})\\s*분)?|\\s*:\\s*([0-5]\\d)|\\s+(\\d{1,2})\\s*분|(?=\\s*$))")
    private data class Reading(val hour: Int, val minute: Int, val start: Int, val end: Int, val unit: Boolean)

    fun repair(line: TextLine, today: LocalDate): TextLine {
        if (line.width <= 0 || ActivityExtractor.hasTime(line.text)) return line
        val dates = KoreanDateParser.mentionedDates(line.text, today)
        if (dates.isEmpty()) return line
        fun read(text: String): Reading? {
            if (KoreanDateParser.mentionedDates(text, today) != dates) return null
            val dateEnd = KoreanDateParser.parse(text, today).matchedRanges.maxOfOrNull { it.last + 1 } ?: return null
            val start = dateEnd + prefix.find(text.substring(dateEnd))!!.value.length
            val match = clock.find(text.substring(start)) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = (match.groupValues[3].ifEmpty { match.groupValues[4] }.ifEmpty { match.groupValues[5] }).toIntOrNull() ?: 0
            if (hour !in 0..23 || minute !in 0..59) return null
            val tail = text.substring(start + match.value.length)

            if (Regex("^\\s*(?:호|원|명|개|시간|분간|간)").containsMatchIn(tail)) return null
            return Reading(hour, minute, start, start + match.value.length, match.groupValues[2].isNotEmpty() || match.groupValues[4].isNotEmpty())
        }
        val current = read(line.text) ?: run {
            val dateEnd=KoreanDateParser.parse(line.text,today).matchedRanges.maxOfOrNull { it.last+1 } ?: return line
            val tail=line.text.substring(dateEnd).replaceFirst(prefix,"")
            val broken=Regex("^([0-9BOIlS]{1,2})[ \\t]*시(?!간)").find(tail)?.groupValues?.get(1)

            return if(broken?.any(Char::isLetter)==true)line.copy(requiresReview=true)else line
        }
        val others = (line.alternatives + listOfNotNull(line.numericReading?.takeIf { line.numericConfidence >= .90f }))
            .distinct().filter { it != line.text }.mapNotNull(::read)
        val same = others.filter { it.hour == current.hour && it.minute == current.minute }
        if (same.isEmpty() || (!current.unit && same.none { it.unit })) return line
        if (others.any { it.hour != current.hour || it.minute != current.minute }) return line
        val replacement = "${current.hour}시" + if (current.minute == 0) "" else " ${current.minute}분"
        return line.copy(text = line.text.replaceRange(current.start, current.end, replacement + " ").trimEnd(),
            alternatives = (line.alternatives + line.text).distinct())
    }
}

object OcrEvidenceFusion {
    fun combine(primary: RecognizedText, korean: RecognizedText, today: LocalDate=LocalDate.now()): RecognizedText {
        if(primary.isEmpty)return korean.copy(sourceTexts=listOf(primary.text,korean.text))
        if(korean.isEmpty)return primary.copy(sourceTexts=listOf(primary.text,korean.text))
        val used=mutableSetOf<Int>()
        val sideDateConflicts=mutableSetOf<TextLine>()
        val reference=KoreanDateParser.referenceDate(primary.text,today)
        val lines=korean.lines.map { line ->
            val match=primary.lines.withIndex().filter { it.index !in used && comparable(it.value,line) }
                .maxByOrNull { overlap(it.value,line) }
            if(match==null)return@map line
            used+=match.index
            val other=match.value
            val primaryDates=KoreanDateParser.mentionedDates(other.text,reference)
            val koreanDates=KoreanDateParser.mentionedDates(line.text,reference)

            val sideDate=if(primaryDates.isNotEmpty() && koreanDates.isEmpty() && other.width>line.width*1.4)
                korean.lines.singleOrNull { peer -> peer!==line && peer.left>=line.left+line.width-line.height*.3 &&
                    overlap(other,peer)>=.55 &&
                    kotlin.math.abs(peer.top+peer.height/2.0-line.top-line.height/2.0)<=maxOf(peer.height,line.height)*.75 &&
                    KoreanDateParser.mentionedDates(peer.text,reference).isNotEmpty() } else null
            if(sideDate!=null) {
                val peerDates=KoreanDateParser.mentionedDates(sideDate.text,reference)
                val peerWeekday=weekdayEvidence(sideDate.text,reference)
                if(peerDates!=primaryDates && !(peerWeekday>0 && peerWeekday>weekdayEvidence(other.text,reference)))
                    sideDateConflicts+=sideDate
                return@map line
            }
            val alternatives=listOf(other.text,line.text).distinct()
            when {
                primaryDates.isNotEmpty() && koreanDates.isEmpty() -> line.copy(text=other.text,alternatives=alternatives)
                primaryDates.isNotEmpty() && koreanDates.isNotEmpty() && primaryDates!=koreanDates -> {
                    val p=weekdayEvidence(other.text,reference)
                    val k=weekdayEvidence(line.text,reference)
                    when {
                        primaryDates.containsAll(koreanDates) &&
                            (other.width>line.width*1.4 || other.height>line.height*1.5) -> line.copy(alternatives=alternatives)

                        primaryDates.size==2 && koreanDates.size==1 && primaryDates.containsAll(koreanDates) &&
                            Regex("[~〜–—-]").containsMatchIn(other.text) && KoreanDateParser.parse(other.text,reference).end!=null ->
                            line.copy(text=other.text,alternatives=alternatives)
                        koreanDates.size==2 && primaryDates.size==1 && koreanDates.containsAll(primaryDates) &&
                            Regex("[~〜–—-]").containsMatchIn(line.text) && KoreanDateParser.parse(line.text,reference).end!=null ->
                            line.copy(alternatives=alternatives)
                        p>k && p>0 -> line.copy(text=other.text,alternatives=alternatives)
                        k>p && k>0 -> line.copy(alternatives=alternatives)
                        else -> line.copy(alternatives=alternatives,requiresReview=true)
                    }
                }
                else -> line.copy(alternatives=alternatives)
            }
        }.toMutableList()
        primary.lines.forEachIndexed { i,line ->
            if(i !in used && line.confidence>=.8f && KoreanDateParser.mentionedDates(line.text,reference).isNotEmpty() &&
                korean.lines.none { overlap(it,line)>.3 })lines+=line
        }
        return RecognizedText(lines.map { line -> reconcileLine(line,reference).let { result ->
            if(sideDateConflicts.any { it.left==line.left && it.top==line.top })result.copy(requiresReview=true)else result
        } }.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left }),
            listOf(primary.text,korean.text),korean.tableCells,korean.dateRangeLinks)
    }

    internal fun reconcileLine(line: TextLine,today: LocalDate): TextLine {
        val readings=(listOf(line.text)+line.alternatives).distinct()
        val dates=KoreanDateParser.mentionedDates(line.text,today)
        val agreeing=readings.count { KoreanDateParser.mentionedDates(it,today)==dates }
        val explicitRange=readings.firstOrNull { it!=line.text && dates.size==2 &&
            KoreanDateParser.mentionedDates(it,today)==dates && KoreanDateParser.parse(it,today).end!=null &&
            KoreanDateParser.parse(line.text,today).end==null }
        val resolved=when {

            explicitRange!=null -> line.copy(text=explicitRange)
            dates.isEmpty() -> {
                val valid=readings.filter { KoreanDateParser.mentionedDates(it,today).isNotEmpty() }
                val groups=valid.groupBy { KoreanDateParser.mentionedDates(it,today) }
                if(groups.size==1)line.copy(text=valid.first(),requiresReview=false) else line
            }
            dates.isNotEmpty() && agreeing>=2 -> line.copy(requiresReview=false)
            dates.size==1 -> {
                val complete=readings.filter { text ->
                    val candidate=KoreanDateParser.mentionedDates(text,today)
                    candidate.size==2 && candidate.containsAll(dates) &&
                        Regex("[~〜–—-]").containsMatchIn(text) && KoreanDateParser.parse(text,today).end!=null }

                if(complete.isNotEmpty() && complete.map { KoreanDateParser.mentionedDates(it,today) }.distinct().size==1)
                    line.copy(text=complete.first(),requiresReview=false) else line
            }
            else -> line
        }
        return ClockEvidenceRepair.repair(NumericEvidenceRepair.repair(resolved,today),today)
    }

    private fun comparable(a:TextLine,b:TextLine):Boolean = a.width>0 && b.width>0 &&
        a.width.toDouble()/b.width in .45..2.2 && overlap(a,b)>=.55

    private fun overlap(a:TextLine,b:TextLine):Double {
        val w=(min(a.left+a.width,b.left+b.width)-max(a.left,b.left)).coerceAtLeast(0)
        val h=(min(a.top+a.height,b.top+b.height)-max(a.top,b.top)).coerceAtLeast(0)
        return w.toDouble()*h/min((a.width.toLong()*a.height).coerceAtLeast(1),(b.width.toLong()*b.height).coerceAtLeast(1))
    }

    private fun weekdayEvidence(text:String,today:LocalDate):Int {
        val weekday=Regex("[.(（\\[\\s]([월화수목금토일])(?:요일)?[)）.\\]\\s]")
        var result=0
        weekday.findAll(text).forEach { match ->
            val dates=KoreanDateParser.parseAll(text.substring(0,match.range.first),today)
            val date=dates.lastOrNull()?.let { it.end ?: it.start }?.toLocalDate() ?: return@forEach
            val expected="월화수목금토일".indexOf(match.groupValues[1])+1
            result+=if(date.dayOfWeek.value==expected)1 else -1
        }
        return result
    }
}

class OcrFieldCorrector(source: RecognizedText) {
    private val fromImage = source.lines.any { it.height > 0 }
    private val readings = source.lines.flatMap { listOf(it.text) + it.alternatives } + source.sourceTexts
    private val words = readings.flatMap { KOREAN_WORD.findAll(it).map { match -> match.value }.toList() }.toSet()
    private val context = readings.joinToString("\n")
    private val contestContext = CONTEST_HINTS.count { it in context } >= 2

    fun activity(value: ActivityExtraction): ActivityExtraction = value.copy(
        title = title(value.title),
        events = value.events.map(::event),
    )

    fun event(value: ExtractedEvent): ExtractedEvent = value.copy(
        title = value.title?.let(::title),
        place = value.place?.let { correct(it, fixContestTerms = false) },
    )

    fun title(value: String): String = correct(value, fixContestTerms = true)

    private fun correct(value: String, fixContestTerms: Boolean): String {

        if (!fromImage) return value
        val protected = LINK.findAll(value).map { it.range }.toList()
        return KOREAN_WORD.replace(value) { match ->
            if (protected.any { match.range.first in it }) return@replace match.value

            val raw = match.value
            val clean = raw.trimEnd { it in 'ㄱ'..'ㅎ' || it in 'ㅏ'..'ㅣ' }
            var word = if (raw.length - clean.length in 1..2 && clean.length >= 3 &&
                clean.all { it in '가'..'힣' } && clean in words) clean else raw
            if (fixContestTerms) {
                for ((misread, printed) in TERMS) {
                    val supported = when (printed) {
                        "공모전" -> context.contains(printed) || contestContext
                        "숏폼" -> context.contains(printed) || (contestContext && "영상" in context)
                        else -> false
                    }
                    if (!supported) continue

                    val suffix = SUFFIXES.firstOrNull { word.endsWith(misread + it) } ?: continue
                    word = word.dropLast(misread.length + suffix.length) + printed + suffix
                    break
                }
            }
            word
        }
    }

    private companion object {
        val KOREAN_WORD = Regex("[가-힣ㄱ-ㅎㅏ-ㅣ]+")
        val LINK = Regex("(?:https?://|www\\.)\\S+|\\S+@\\S+|\\S+\\.(?:com|net|org|kr)(?:/\\S*)?", RegexOption.IGNORE_CASE)
        val CONTEST_HINTS = listOf("공모주제", "공모기간", "공모분야", "공모대상", "공모방법", "접수기간", "시상", "응모", "출품")
        val TERMS = listOf(
            "공모젠" to "공모전", "공모젼" to "공모전", "곰모전" to "공모전", "공오전" to "공모전",
            "숫ㅇ폼" to "숏폼", "숫폼" to "숏폼",
        )
        val SUFFIXES = listOf("", "의", "을", "은", "이", "에", "과", "도", "에서", "으로")
    }
}

internal object DocumentYearEvidence {
    private val yearOnly = Regex("^(20\\d{2})(년)?$")

    fun resolve(source: RecognizedText, today: LocalDate): RecognizedText {
        val headings = source.lines.take(8).filter { yearOnly.matches(it.text.trim()) && it.width > 0 }
        if (headings.size != 1) return source
        val heading = headings.single()
        val old = yearOnly.matchEntire(heading.text.trim())!!.groupValues[1].toInt()

        if (heading.confidence !in .01f.. .89f || heading.numericConfidence < .95f ||
            source.lines.any { it !== heading && Regex("20\\d{2}\\s*[년./-]\\s*\\d{1,2}\\s*[월./-]").containsMatchIn(it.text) }) return source
        val numeric = yearOnly.matchEntire(heading.numericReading.orEmpty().trim())?.groupValues?.get(1)?.toIntOrNull() ?: return source
        val alternatives = heading.alternatives.mapNotNull { yearOnly.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }.toSet()
        if (numeric == old || numeric !in alternatives) return source

        fun observations(year: Int) = source.lines.filter { it !== heading && !ScheduleSemantics.nonEvent(it.text) }
            .flatMap { PrintedWeekdayGuard.observations(it.text, today.withYear(year)) }.distinct()
        val current = observations(old)
        val candidate = observations(numeric)
        if (candidate.map { it.date }.distinct().size < 3 || candidate.any { !it.agrees } ||
            current.count { !it.agrees } < 3) return source

        if (alternatives.any { it != numeric && observations(it).let { checks -> checks.size >= 3 && checks.all { c -> c.agrees } } }) return source
        val suffix = if (heading.text.trim().endsWith("년")) "년" else ""
        return source.copy(lines = source.lines.map { line -> if (line !== heading) line else line.copy(
            text = "$numeric$suffix", alternatives = (listOf(line.text) + line.alternatives).distinct()) },
            sourceTexts = source.sourceTexts.ifEmpty { listOf(source.text) })
    }
}

internal object PrintedWeekdayGuard {
    private val weekday=Regex("[.(（\\[]\\s*([월화수목금토일])(?:요일)?(?=[)）.@\\]\\s]|$)")
    private val bareWeekday=Regex("(?<![가-힣])([월화수목금토일])요일(?=$|[\\s\\d:：])")
    private val english=Regex("(?i)(?<![A-Za-z])(Mon(?:day)?|Tue(?:sday)?|Wed(?:nesday)?|Thu(?:rsday)?|Fri(?:day)?|Sat(?:urday)?|Sun(?:day)?)(?![A-Za-z])")
    private val englishDays=listOf("mon","tue","wed","thu","fri","sat","sun")
    data class Observation(val date:LocalDate,val weekday:Int) {
        val agrees get() = date.dayOfWeek.value == weekday
    }
    fun observations(text:String,today:LocalDate):List<Observation> {
        val dates=KoreanDateParser.datesWithRanges(text,today)
        fun observe(match:MatchResult,expected:Int):Observation? {
            val candidate=dates.lastOrNull { it.second.last<match.range.first } ?: return null
            val gap=text.substring(candidate.second.last+1,match.range.first)
            if(gap.length>8 || !gap.matches(Regex("[.\\s(（）\\[:：]*")))return null
            return Observation(candidate.first,expected)
        }
        return (weekday.findAll(text).mapNotNull { observe(it,"월화수목금토일".indexOf(it.groupValues[1])+1) } +
            bareWeekday.findAll(text).mapNotNull { observe(it,"월화수목금토일".indexOf(it.groupValues[1])+1) } +
            english.findAll(text).mapNotNull { observe(it,englishDays.indexOf(it.groupValues[1].take(3).lowercase(java.util.Locale.ROOT))+1) }).distinct().toList()
    }
    fun conflicts(text:String,today:LocalDate):Boolean = observations(text,today).any { !it.agrees }
}

internal object RepeatedRangeEvidence {
    fun repair(source:RecognizedText,today:LocalDate):RecognizedText {
        val reference=KoreanDateParser.referenceDate(source.text,today)
        val supported=source.lines.filter { it.width>it.height && it.confidence>=.95f }
            .flatMap { KoreanDateParser.mentionedDates(it.text,reference) }.toSet()
        if(supported.size<2)return source
        val lines=source.lines.map { line ->
            val compact=line.text.filterNot(Char::isWhitespace)
            if(line.width<=0 || line.height<=line.width*3 || !compact.matches(Regex("[0-9./~〜–—-]+")) ||
                KoreanDateParser.mentionedDates(compact,reference).size!=2 || KoreanDateParser.parse(compact,reference).end!=null)return@map line
            val choices=line.alternatives.filter { other ->
                val value=other.filterNot(Char::isWhitespace)
                value.startsWith(compact) && value.length==compact.length+1 && value.last().isDigit() &&
                    KoreanDateParser.parse(value,reference).end!=null &&
                    KoreanDateParser.mentionedDates(value,reference).let { it.size==2 && supported.containsAll(it) }
            }.distinctBy { it.filterNot(Char::isWhitespace) }
            if(choices.size!=1)line else line.copy(text=choices.single(),
                alternatives=(listOf(line.text)+line.alternatives).distinct())
        }
        return source.copy(lines=lines,sourceTexts=source.sourceTexts.ifEmpty { listOf(source.text) })
    }
}
