package com.moa.schedulehub.core.llm

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

object KoreanDateParser {

    private val YMD = Regex("""(20\d{2})[ \t]*[.,\-/년][ \t]*(\d{1,2})[ \t]*[.,\-/월][ \t]*(\d{1,2})(?!\d)[ \t]*일?""")
    private val SHORT_YMD = Regex("""(?<![\d.])(?<!\d:)(\d{2})[ \t]*[./년][ \t]*(\d{1,2})[ \t]*[./월][ \t]*(\d{1,2})(?!\d)[ \t]*일?""")
    private val MD_KO = Regex("""(\d{1,2})[ \t]*월[ \t]*(\d{1,2})[ \t]*(?:일|(?=[（(][월화수목금토일](?:요일)?[）)]))""")
    private val MD_SEP = Regex("""(?<![\d.])(\d{1,2})[ \t]*[./][ \t]*(\d{1,2})(?:(?!\d|[./]\d)|(?=(?:[01]\d|2[0-3]):[0-5]\d))""")
    private const val EN_MONTH = "Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?"
    private val MONTH_FIRST = Regex("""(?i)(?<![A-Za-z])($EN_MONTH)(?:\.[ \t]*|[ \t]+)(\d{1,2})(?:st|nd|rd|th)?(?:[ \t]*,[ \t]*(20\d{2})|[ \t]+(20\d{2}))?(?![A-Za-z0-9:])""")
    private val DAY_FIRST = Regex("""(?i)(?<!\d)(\d{1,2})(?:st|nd|rd|th)?[ \t]+($EN_MONTH)\.?(?:[ \t]*,?[ \t]+(20\d{2}))?(?![A-Za-z])""")
    private val englishMonths = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val SHORT_END = Regex("""^[ \t]*\.?[ \t]*(?:[（(\[][^\n)）\]]{0,4}[）)\]][ \t]*)?[~〜\-–—][ \t]*(\d{1,2})(?:[ \t]*일|[ \t]*\.?[ \t]*[（(\[](?:[월화수목금토일](?:요일)?)?[）)\]]|(?=[ \t]*\.?[ \t]*(?:$|\n|[)）\]]|[（(]?매주))|(?=[ \t]+(?:오전|오후)?[ \t]*(?:[01]?\d|2[0-3])(?:시|:[0-5]\d)))""")
    private val LABELED_SHORT_END = Regex("""(?i)^[ \t]*\.?[ \t]*(?:\((?:Mon|Tue|Wed|Thu|Fri|Sat|Sun|[월화수목금토일])\)[ \t]*)?[~〜\-–—][ \t]*(\d{1,2})(?!\d)(?=[ \t]*(?:[:：](?![ \t]*\d)|\((?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\)|\((?:전분야|분야별)[ \t]*접수\)|\(\d+박[ \t]*\d+일\)|,))""")
    private val RANGE_SEP = Regex("""[~〜\-–—→⇒▶]|부터""")
    private val DEADLINE_HINT = Regex("""마감|까지|접수|신청|모집|등록|[~〜]|Due\s*Date""",RegexOption.IGNORE_CASE)
    private val EVENT_HINT = Regex("""일시|일자|날짜|행사일|개최|진행|시작|공연|상영""")

    private val TIME_AMPM = Regex("""(오전|오후|아침|저녁)\s*(\d{1,2})(?:\s*시\s*(\d{1,2})?\s*분?|\s*:\s*(\d{2}))""")
    private val TIME_COLON = Regex("""(?i)(?<!\d)(\d{1,2})[ \t]*:[ \t]*(\d{2})(?!\d)(?:[ \t]*(AM|PM)(?![A-Za-z]))?""")
    private val TIME_HOUR = Regex("""(?<!\d)(\d{1,2})[ \t]*시(?![ \t]*간)(?:[ \t]*(\d{1,2})[ \t]*분)?""")
    private val TIME_RANGE = Regex("""(?<!\d)((?:오전|오후|아침|저녁)?\s*\d{1,2}\s*(?::\s*\d{2}|시(?:\s*\d{1,2}\s*분)?)?(?:\s*[AP]M)?)\s*[~〜–—-]\s*((?:오전|오후|아침|저녁)?\s*\d{1,2}\s*(?::\s*\d{2}|시(?:\s*\d{1,2}\s*분)?)(?:\s*[AP]M)?)""",RegexOption.IGNORE_CASE)

    data class Found(
        val start: LocalDateTime?,
        val end: LocalDateTime?,

        val matchedRanges: List<IntRange> = emptyList(),
    )

    private enum class Role { EVENT, DEADLINE, PLAIN }

    private data class Hit(val date: LocalDate, val range: IntRange, val role: Role, val monthList:Boolean=false)
    private data class DateKey(val text:String,val reference:LocalDate)

    private val dateCache=LinkedHashMap<DateKey,List<Hit>>(256,.75f,true)
    internal fun cachedDateEntryCount():Int=synchronized(dateCache) { dateCache.size }
    internal fun clearDateCache()=synchronized(dateCache) { dateCache.clear() }

    fun parse(text: String, today: LocalDate = LocalDate.now()): Found {
        val hits = collectDates(text, today)
        if (hits.isEmpty()) return Found(null, null)

        val ranges = hits.map { it.range }

        if (hits.size >= 2 && looksLikeRange(text, ranges)) {
            val first = hits[0]
            val last = hits[1]
            val middle = text.substring(first.range.last + 1, last.range.first)
            val tail = text.substring(last.range.last + 1, hits.getOrNull(2)?.range?.first ?: lineEnd(text,last.range.last))
            val endDate = if (last.date.isBefore(first.date) && first.date.monthValue == 12 && last.date.monthValue == 1) last.date.plusYears(1) else last.date
            if (endDate.isBefore(first.date)) return Found(first.date.atStartOfDay(), null, ranges)

            val sharedHours=TIME_RANGE.find(tail)
            if(parseTime(middle)==null && sharedHours!=null &&
                ScheduleSemantics.role(text) in setOf(com.moa.schedulehub.core.model.ScheduleRole.EVENT,com.moa.schedulehub.core.model.ScheduleRole.EDUCATION) &&
                !Regex("문의|상담|업무|접수|신청").containsMatchIn(tail)) {
                val hours=parse("${first.date} ${sharedHours.value}",today)
                if(hours.start!=null && hours.end!=null)return Found(hours.start,endDate.atTime(hours.end.toLocalTime()),ranges)
            }
            return Found(
                start = atTime(first.date, middle, LocalTime.MIDNIGHT),
                end = atTime(endDate, tail, LocalTime.of(23, 59)),
                matchedRanges = ranges,
            )
        }

        val picked = hits.filter { it.role == Role.EVENT }
            .ifEmpty { hits.filter { it.role == Role.PLAIN } }
            .ifEmpty { hits }

        val usable = picked.filter { !it.date.isBefore(today.minusDays(GRACE_DAYS)) }
        val chosen = if (usable.isNotEmpty()) usable.minBy { it.date } else picked.maxBy { it.date }
        val timeText = text.substring(chosen.range.last + 1, lineEnd(text,chosen.range.last))
        val time = parseTime(timeText)

        if(hits.size==1 && Regex("^[ \\t]*\\.?[ \\t]*(?:[（(][월화수목금토일](?:요일)?[）)][ \\t]*)?[~〜–—-](?:[ \\t]*$|[ \\t]*[^0-9\\s])").containsMatchIn(timeText))
            return Found(chosen.date.atStartOfDay(),null,ranges)

        if(hits.size==1 && Regex("^\\s*[.()（）월화수목금토일]*\\s*[~〜–—-]\\s*\\d{1,2}[/월]").containsMatchIn(timeText) && time==null)
            return Found(chosen.date.atStartOfDay(),null,ranges)

        if (Regex("부터|시작").containsMatchIn(timeText) && !Regex("까지|마감").containsMatchIn(timeText)) {
            val start=atTime(chosen.date,timeText,LocalTime.MIDNIGHT)
            val duration=Regex("(?:부터)?[ \\t]*(\\d{1,3})[ \\t]*분간").find(timeText)?.groupValues?.get(1)?.toLongOrNull()
            return Found(start,if(time!=null && duration!=null && duration in 1..720)start.plusMinutes(duration)else null,ranges)
        }
        TIME_RANGE.find(timeText)?.let { range ->
            val first=range.groupValues[1].trim().let { if(it.lastOrNull()?.isDigit()==true && !it.contains(':'))"${it}시"else it }
            val start=atTime(chosen.date,first,LocalTime.MIDNIGHT)
            val meridiem=Regex("오전|오후|아침|저녁|[AP]M",RegexOption.IGNORE_CASE).find(first)?.value?.uppercase(java.util.Locale.ROOT)
            val last=range.groupValues[2].let {

                if(meridiem=="오전" && Regex("^\\s*12(?=\\s*[:시])").containsMatchIn(it))it
                else if(meridiem!=null && !Regex("오전|오후|아침|저녁|[AP]M",RegexOption.IGNORE_CASE).containsMatchIn(it))
                    if(meridiem in setOf("AM","PM"))it+meridiem else meridiem+it else it
            }
            val end=atTime(chosen.date,last,LocalTime.MIDNIGHT)
            return Found(start,end.takeIf { it.isAfter(start) },ranges)
        }

        val deadlineOnly = picked.all { it.role == Role.DEADLINE }
        return if (deadlineOnly && time == null && !MIDNIGHT_24.containsMatchIn(timeText) && !Regex("자정\\s*(?:까지|마감)").containsMatchIn(timeText)) {
            Found(
                start = chosen.date.atTime(LocalTime.of(0, 0)),
                end = chosen.date.atTime(LocalTime.of(23, 59)),
                matchedRanges = ranges,
            )
        } else {
            Found(
                start = atTime(chosen.date,timeText,LocalTime.MIDNIGHT),
                end = null,
                matchedRanges = ranges,
            )
        }
    }

    fun mentionedDates(text: String, today: LocalDate = LocalDate.now()): Set<LocalDate> =
        collectDates(text, today).map { it.date }.toSet()

    internal fun datesWithRanges(text:String,today:LocalDate):List<Pair<LocalDate,IntRange>> =
        collectDates(text,today).map { it.date to it.range }

    fun parseAll(text: String, today: LocalDate = LocalDate.now()): List<Found> {
        val hits=collectDates(text,today)

        if(hits.size>=2 && hits.zipWithNext().all { (a,b) ->
                text.substring(a.range.last+1,b.range.first)
                    .replace(Regex("[()（）월화수목금토일요일.\\s]"),"").matches(Regex("[/,·ㆍ]+")) }) {
            val tail=text.substring(hits.last().range.last+1)
            if(parseTime(tail)!=null && !Regex("매주|매일|문의|업무|상담").containsMatchIn(tail))
                return hits.map { hit -> parse("${hit.date} $tail",today).copy(matchedRanges=listOf(hit.range)) }
        }
        if(hits.size==1) {
            val hit=hits.single()
            val tail=text.substring(hit.range.last+1)
            val times=TIME_RANGE.findAll(tail).toList()

            if(times.size>1 && !Regex("한국\\s*시간|현지\\s*시간|미얀마|UTC|GMT|KST|시간대",RegexOption.IGNORE_CASE).containsMatchIn(tail)) {
                return times.map { match -> parse(text.substring(0,hit.range.last+1)+" "+match.value,today).copy(matchedRanges=listOf(hit.range)) }
            }
        }
        if(hits.size<=2 && (hits.size<2 || looksLikeRange(text,hits.map { it.range }))) return listOf(parse(text,today))
        val result=mutableListOf<Found>()
        var index=0
        while(index<hits.size) {
            val current=hits[index]
            val next=hits.getOrNull(index+1)
            val paired=next!=null && looksLikeRange(text,listOf(current.range,next.range))
            val after=hits.getOrNull(index+if(paired)2 else 1)?.range?.first ?: text.length
            val begin=if(index==0)0 else current.range.first
            if(current.monthList) {

                result+=parse("${current.date} ${text.substring(current.range.last+1,after)}",referenceDate(text,today))
                    .copy(matchedRanges=listOf(current.range))
            } else {
                val found=parse(text.substring(begin,after),referenceDate(text,today))
                result += found.copy(matchedRanges=found.matchedRanges.map { (it.first+begin)..(it.last+begin) })
            }
            index+=if(paired)2 else 1
        }
        return result
    }

    fun referenceDate(text: String, today: LocalDate): LocalDate {
        val relevant=text.lineSequence().filterNot(ScheduleSemantics::nonEvent).joinToString("\n")
        val year = YMD.findAll(relevant).firstOrNull { validDateEnding(relevant,it.range) }?.groupValues?.get(1)?.toIntOrNull()
            ?: MONTH_FIRST.findAll(text).mapNotNull { it.groupValues[3].toIntOrNull() ?: it.groupValues[4].toIntOrNull() }.firstOrNull()
            ?: DAY_FIRST.findAll(text).mapNotNull { it.groupValues[3].toIntOrNull() }.firstOrNull()

            ?: text.lineSequence().take(8).mapNotNull { line ->
                Regex("^(20\\d{2})(?:년)?(?=\\s|$|[A-Za-z])").find(line.trim())
                    ?.groupValues?.get(1)?.toIntOrNull()
            }.firstOrNull()
            ?: today.year
        return today.withYear(year)
    }

    private fun collectDates(text: String, today: LocalDate): List<Hit> {
        if(text.length>1024)return collectDatesUncached(text,today)
        val key=DateKey(text,today)
        synchronized(dateCache) { dateCache[key] }?.let { return it }
        val result=collectDatesUncached(text,today)
        synchronized(dateCache) {
            dateCache[key]=result
            while(dateCache.size>256)dateCache.remove(dateCache.keys.first())
        }
        return result
    }

    private fun collectDatesUncached(text: String, today: LocalDate): List<Hit> {
        val found = mutableListOf<Hit>()
        val occupied = ambiguousMonthRanges(text).toMutableList()
        val reference = referenceDate(text,today)

        fun addEnglish(match: MatchResult, month: String, day: String, year: String) {
            if (occupied.any { overlaps(it, match.range) }) return
            val monthNumber = englishMonths.indexOf(month.take(3).lowercase(java.util.Locale.ROOT)) + 1
            runCatching { LocalDate.of(year.toIntOrNull() ?: reference.year, monthNumber, day.toInt()) }
                .getOrNull()?.let {
                    found += Hit(it, match.range, roleOf(text, match.range.first))
                    occupied += match.range
                }
        }

        DAY_FIRST.findAll(text).forEach { m -> addEnglish(m, m.groupValues[2], m.groupValues[1], m.groupValues[3]) }
        MONTH_FIRST.findAll(text).forEach { m ->
            addEnglish(m, m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { m.groupValues[4] })
        }

        YMD.findAll(text).filter { m -> validDateEnding(text,m.range) && occupied.none { overlaps(it,m.range) } }.mapNotNull { m ->
            runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull()?.let { Hit(it, m.range, roleOf(text, m.range.first)) }
        }.forEach { found += it; occupied += it.range }

        Regex("(?<![\\d./])(\\d{1,2}\\.\\d{1,2})(?:[ \\t]*/[ \\t]*\\d{1,2}\\.\\d{1,2})+(?![\\d./])")
            .findAll(text).forEach { list ->
                if(occupied.any { overlaps(it,list.range) } || isQuantity(text,list.range) || !validDateEnding(text,list.range))return@forEach
                val tokens=Regex("(\\d{1,2})\\.(\\d{1,2})").findAll(list.value).toList()
                val days=tokens.map { monthDay(it.groupValues[1],it.groupValues[2],reference) }
                if(days.any { it==null })return@forEach
                tokens.forEachIndexed { index,token ->
                    val range=(list.range.first+token.range.first)..(list.range.first+token.range.last)
                    found+=Hit(days[index]!!,range,roleOf(text,list.range.first),monthList=true);occupied+=range
                }
            }

        SHORT_YMD.findAll(text).filterNot { m -> occupied.any { overlaps(it,m.range) } ||

            !validDateEnding(text,m.groups[3]!!.range) ||
                Regex("^[ \\t]*(?:시|:[ \\t]*\\d)").containsMatchIn(text.substring(m.groups[3]!!.range.last+1)) }.forEach { m ->
            runCatching { LocalDate.of(2000+m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt()) }
                .getOrNull()?.let { found += Hit(it,m.range,roleOf(text,m.range.first)); occupied += m.range }
        }

        MD_KO.findAll(text).filterNot { m -> occupied.any { overlaps(it, m.range) } || !validDateEnding(text,m.range) }.mapNotNull { m ->
            monthDay(m.groupValues[1], m.groupValues[2], reference)
                ?.let { Hit(it, m.range, roleOf(text, m.range.first)) }
        }.forEach { found += it; occupied += it.range }

        Regex("(?<=[~〜–—-])[ \\t]*(\\d{1,2})월[ \\t]*(\\d{1,2})(?!\\d)(?=[ \\t]*(?:$|\\n|[（(]\\d+[ \\t]*주[）)]))")
            .findAll(text).filterNot { m -> occupied.any { overlaps(it,m.range) } }.forEach { m ->
                monthDay(m.groupValues[1],m.groupValues[2],reference)?.let {
                    found+=Hit(it,m.range,roleOf(text,m.range.first));occupied+=m.range
                }
            }

        MD_SEP.findAll(text).filterNot { m -> occupied.any { overlaps(it, m.range) } || isQuantity(text, m.range) || !validDateEnding(text,m.range) }.mapNotNull { m ->
            monthDay(m.groupValues[1], m.groupValues[2], reference)
                ?.let { Hit(it, m.range, roleOf(text, m.range.first)) }
        }.forEach { found += it; occupied += it.range }

        Regex("(?<![\\d년])(\\d{1,2})월[ \\t]*[:：][ \\t]*(\\d{1,2}(?:[ \\t]*[,·][ \\t]*\\d{1,2})+)[ \\t]*일?(?=$|\\n|[)）])")
            .findAll(text).forEach { list ->
                val month=list.groupValues[1].toInt()
                val body=list.groups[2]!!
                val tokens=Regex("\\d{1,2}").findAll(body.value).toList()
                val dates=tokens.map { token -> runCatching { LocalDate.of(reference.year,month,token.value.toInt()) }.getOrNull() }
                if(dates.any { it==null })return@forEach
                tokens.forEachIndexed { index,token ->
                    val range=(if(index==0)list.range.first else body.range.first+token.range.first)..(body.range.first+token.range.last)
                    if(occupied.none { overlaps(it,range) }) {
                        found+=Hit(dates[index]!!,range,roleOf(text,list.range.first),monthList=true);occupied+=range
                    }
                }
            }

        found.toList().forEach { start ->
            val tail=text.substring(start.range.last+1)
            val match = SHORT_END.find(tail) ?: LABELED_SHORT_END.find(tail) ?: return@forEach
            val dayGroup = match.groups[1]!!
            val range = (start.range.last+1+dayGroup.range.first)..(start.range.last+1+dayGroup.range.last)
            if (occupied.any { overlaps(it,range) }) return@forEach
            runCatching { start.date.withDayOfMonth(dayGroup.value.toInt()) }.getOrNull()?.let {
                found += Hit(it,range,start.role); occupied += range
            }
        }

        found.toList().forEach { start ->
            var offset=start.range.last+1
            while(offset<text.length) {
                val m=Regex("^[ \\t]*[,、·][ \\t]*(\\d{1,2})[ \\t]*일").find(text.substring(offset)) ?: break
                val day=m.groups[1]!!
                val range=(offset+day.range.first)..(offset+m.range.last)
                if(occupied.any { overlaps(it,range) })break
                val date=runCatching { start.date.withDayOfMonth(day.value.toInt()) }.getOrNull() ?: break
                found+=Hit(date,range,start.role);occupied+=range
                offset+=m.range.last+1
            }
        }

        return found.sortedBy { it.range.first }
    }

    private fun overlaps(a: IntRange, b: IntRange): Boolean = a.first <= b.last && b.first <= a.last

    private fun ambiguousMonthRanges(text: String): List<IntRange> =
        Regex("""(?<!\d)20\d{2}[ \t]*[.년][ \t]*(?:0?[1-9]|1[0-2])[ \t]*[-–—][ \t]*(?:0?[1-9]|1[0-2])(?!\d)""")
            .findAll(text).filter { match ->
                val tail = text.substring(match.range.last + 1)
                !Regex("""^[ \t]*\.?[ \t]*(?:일|[（(](?:[월화수목금토일](?:요일)?|Mon|Tue|Wed|Thu|Fri|Sat|Sun)[）)])""",
                    RegexOption.IGNORE_CASE).containsMatchIn(tail)
            }.map { it.range }.toList()

    private fun validDateEnding(text: String, range: IntRange): Boolean {
        val rest=text.substring(range.last+1)

        if(Regex("^[ \\t]*일차(?:별|$|[ \\t:：()])").containsMatchIn(rest) ||
            (text[range.last]=='일' && Regex("^차(?:별|$|[ \\t:：()])").containsMatchIn(rest)))return false
        if(text[range.last].isWhitespace() || text[range.last]=='일')return true
        val tail=text.substring(range.last+1)
        if(tail.firstOrNull()?.isDigit()==true)return Regex("^(?:[01]\\d|2[0-3]):[0-5]\\d").containsMatchIn(tail)

        if(tail.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' }==true)
            return Regex("^(?:MON|TUE|WED|THU|FRI|SAT|SUN)(?![A-Za-z])",RegexOption.IGNORE_CASE).containsMatchIn(tail)

        return tail.firstOrNull() !in '가'..'힣' || Regex("^(?:일|까지|부터|에서|마감|개별(?:공지|통보)|오전|오후|월요일|화요일|수요일|목요일|금요일|토요일|일요일|[월화수목금토일](?=[~〜–—.,\\s-]|$))").containsMatchIn(tail)
    }

    private fun isQuantity(text: String, range: IntRange): Boolean = Regex(
        """^\s*(?:시간|분간|초간|만원|만\s*원|원|점|배|퍼센트|%|[kKmMgGtT][bB]|[cCmM][mM]|[kK][gG])"""
    ).containsMatchIn(text.substring(range.last + 1))

    private fun roleOf(text: String, index: Int): Role {
        val head = text.substring(lineStart(text, index), index)
        return when {
            EVENT_HINT.containsMatchIn(head) -> Role.EVENT
            DEADLINE_HINT.containsMatchIn(head) -> Role.DEADLINE
            else -> Role.PLAIN
        }
    }

    private fun lineStart(text: String, index: Int): Int =
        text.lastIndexOf('\n', (index - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }

    private fun lineEnd(text: String, index: Int): Int =
        text.indexOf('\n', index).let { if (it < 0) text.length else it }

    private fun looksLikeRange(text: String, ranges: List<IntRange>): Boolean {
        if (ranges.size < 2) return false
        val sortedRanges = ranges.sortedBy { it.first }
        val between = text.substring(
            sortedRanges[0].last + 1,
            sortedRanges[1].first.coerceAtLeast(sortedRanges[0].last + 1),
        )

        return RANGE_SEP.findAll(between).any { separator ->
            between.substring(separator.range.last+1).isBlank() &&
                (separator.value !in setOf("→","⇒","▶") ||
                    between.substring(0,separator.range.first).matches(Regex("[\\s.()（）월화수목금토일요일]*")))
        }
    }

    private fun monthDay(mStr: String, dStr: String, today: LocalDate): LocalDate? {
        val m = mStr.toIntOrNull() ?: return null
        val d = dStr.toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        return runCatching { LocalDate.of(today.year, m, d) }.getOrNull()
    }

    private val MIDNIGHT_24 = Regex("(?<!\\d)24\\s*(?::\\s*00|시)(?!\\d|간)")
    private val NOON = Regex("정오(?=\\s*(?:까지|마감|부터|[,.!?]|$))")
    internal fun hasNoon(text:String)=NOON.containsMatchIn(text)
    private fun atTime(date: LocalDate, text: String, fallback: LocalTime): LocalDateTime {
        val midnight=Regex("자정\\s*(?:까지|마감)").find(text)
        if(midnight!=null && parseTime(text.substring(0,midnight.range.first))==null)return date.plusDays(1).atStartOfDay()
        val first=listOfNotNull(TIME_AMPM.find(text),TIME_COLON.find(text),TIME_HOUR.find(text),MIDNIGHT_24.find(text),NOON.find(text))
            .minByOrNull { it.range.first }?.value.orEmpty()
        return if(MIDNIGHT_24.containsMatchIn(first))date.plusDays(1).atStartOfDay()
        else date.atTime(parseTime(first) ?: fallback)
    }

    private const val GRACE_DAYS = 7L

    private fun parseTime(text: String): LocalTime? {
        if(NOON.containsMatchIn(text))return LocalTime.NOON
        TIME_AMPM.find(text)?.let { m ->
            val pm = m.groupValues[1] in setOf("오후","저녁")
            var h = m.groupValues[2].toIntOrNull() ?: return@let
            val min = m.groupValues[3].toIntOrNull() ?: m.groupValues[4].toIntOrNull() ?: 0
            if (pm && h < 12) h += 12
            if (!pm && h == 12) h = 0
            if (h in 0..23 && min in 0..59) return LocalTime.of(h, min)
        }
        TIME_COLON.find(text)?.let { m ->
            var h = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: return@let
            val meridiem=m.groupValues[3].uppercase(java.util.Locale.ROOT)
            if(meridiem=="PM" && h in 1..11)h+=12
            if(meridiem=="AM" && h==12)h=0
            if (h in 0..23 && min in 0..59) return LocalTime.of(h, min)
        }
        TIME_HOUR.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@let
            val minute=m.groupValues[2].toIntOrNull() ?: 0
            if (h in 0..23 && minute in 0..59) return LocalTime.of(h, minute)
        }
        return null
    }
}
