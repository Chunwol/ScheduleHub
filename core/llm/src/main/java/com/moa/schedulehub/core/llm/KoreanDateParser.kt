package com.moa.schedulehub.core.llm

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 한국어 포스터에 나오는 날짜·시간 표기를 뽑는다.
 *
 * 포스터마다 표기가 제각각이라 여기서 다 잡을 수는 없다.
 * 형태가 뚜렷한 것만 처리하고 나머지는 LLM 이나 사용자 입력에 맡긴다.
 *
 * 처리하는 형태
 *  - 2026.3.15 / 2026-03-15 / 2026/3/15
 *  - 3월 15일 / 3월15일
 *  - 3/15 / 3.15
 *  - 3/15(금) 처럼 요일이 붙은 것
 *  - 3.15 ~ 3.20 기간
 *  - ~3.20 / 3.20까지  (마감만 있는 경우)
 *  - 오후 2시 / 오후 2시 30분 / 14:00 / 14시
 *
 * 연도가 없으면 같은 자료의 연도를 우선 쓰며, 지난 날짜를 임의로 내년으로 바꾸지 않는다.
 *
 * 포스터에는 행사일과 접수 마감일이 같이 적히는 일이 잦다.
 * 캘린더에 들어가야 하는 건 행사일이라 날짜마다 앞에 붙은 말을 보고 구분한다.
 */
object KoreanDateParser {

    // 서로 다른 표 셀의 '10.10.\n10.19'를 2010년 날짜로 합치지 않는다.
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
        /** 날짜를 찾은 자리 (제목 후보에서 빼려고 씀) */
        val matchedRanges: List<IntRange> = emptyList(),
    )

    /** 날짜 앞에 붙은 말로 판단한 성격 */
    private enum class Role { EVENT, DEADLINE, PLAIN }

    private data class Hit(val date: LocalDate, val range: IntRange, val role: Role, val monthList:Boolean=false)
    private data class DateKey(val text:String,val reference:LocalDate)
    // 표의 관계를 비교하는 동안 같은 줄을 여러 번 검사한다. 원문은 디스크에 쓰지 않고 소량만 재사용한다.
    private val dateCache=LinkedHashMap<DateKey,List<Hit>>(256,.75f,true)
    internal fun cachedDateEntryCount():Int=synchronized(dateCache) { dateCache.size }
    internal fun clearDateCache()=synchronized(dateCache) { dateCache.clear() }

    fun parse(text: String, today: LocalDate = LocalDate.now()): Found {
        val hits = collectDates(text, today)
        if (hits.isEmpty()) return Found(null, null)

        val ranges = hits.map { it.range }

        // 날짜가 둘 이상이고 사이에 ~ 나 '부터' 가 있으면 기간으로 본다
        if (hits.size >= 2 && looksLikeRange(text, ranges)) {
            val first = hits[0]
            val last = hits[1]
            val middle = text.substring(first.range.last + 1, last.range.first)
            val tail = text.substring(last.range.last + 1, hits.getOrNull(2)?.range?.first ?: lineEnd(text,last.range.last))
            val endDate = if (last.date.isBefore(first.date) && first.date.monthValue == 12 && last.date.monthValue == 1) last.date.plusYears(1) else last.date
            if (endDate.isBefore(first.date)) return Found(first.date.atStartOfDay(), null, ranges)
            // '교육 9.10~9.11 10:00-17:00'의 두 시각은 같은 교육 범위의 시작/끝이다.
            // 시작 날짜에 별도 시각이 있거나 접수·문의 문맥이면 이 해석을 하지 않는다.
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

        // 행사일 > 아무 말도 안 붙은 날짜 > 마감일 순으로 고른다
        val picked = hits.filter { it.role == Role.EVENT }
            .ifEmpty { hits.filter { it.role == Role.PLAIN } }
            .ifEmpty { hits }
        // 포스터에는 접수 시작일(이미 지남)과 행사일/마감일(앞으로)이 함께 적힌다.
        // 같은 역할의 날짜가 여럿이면 과거의 첫 날짜보다 지금부터 가장 가까운 날짜를 고른다.
        val usable = picked.filter { !it.date.isBefore(today.minusDays(GRACE_DAYS)) }
        val chosen = if (usable.isNotEmpty()) usable.minBy { it.date } else picked.maxBy { it.date }
        val timeText = text.substring(chosen.range.last + 1, lineEnd(text,chosen.range.last))
        val time = parseTime(timeText)
        // '8.21(금)~ 프로그램 시작 전까지'는 끝 날짜가 정해져 있지 않다.
        if(hits.size==1 && Regex("^[ \\t]*\\.?[ \\t]*(?:[（(][월화수목금토일](?:요일)?[）)][ \\t]*)?[~〜–—-](?:[ \\t]*$|[ \\t]*[^0-9\\s])").containsMatchIn(timeText))
            return Found(chosen.date.atStartOfDay(),null,ranges)
        // 기간의 뒤 날짜를 못 읽었다고 시작일 자정까지의 하루 일정으로 바꾸지 않는다.
        if(hits.size==1 && Regex("^\\s*[.()（）월화수목금토일]*\\s*[~〜–—-]\\s*\\d{1,2}[/월]").containsMatchIn(timeText) && time==null)
            return Found(chosen.date.atStartOfDay(),null,ranges)
        // '신청 8월24일부터'는 시작만 알려 준다. 마감 시각을 만들어 넣지 않는다.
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
                // '오전10~12시'의 생략된 끝은 정오. 명시된 '오전12시'와 구분한다.
                if(meridiem=="오전" && Regex("^\\s*12(?=\\s*[:시])").containsMatchIn(it))it
                else if(meridiem!=null && !Regex("오전|오후|아침|저녁|[AP]M",RegexOption.IGNORE_CASE).containsMatchIn(it))
                    if(meridiem in setOf("AM","PM"))it+meridiem else meridiem+it else it
            }
            val end=atTime(chosen.date,last,LocalTime.MIDNIGHT)
            return Found(start,end.takeIf { it.isAfter(start) },ranges)
        }

        // '마감/까지' 만 있고 시각이 없으면 그날 하루로 둔다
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

    /**
     * 글에 적힌 날짜 전부.
     *
     * 모델이 답한 날짜가 원문에 실제로 있는 날인지 확인할 때 쓴다([ExtractionMerger]).
     * 행사일인지 마감일인지는 따지지 않는다. "이 글에 이 날짜가 나오는가" 만 본다.
     */
    fun mentionedDates(text: String, today: LocalDate = LocalDate.now()): Set<LocalDate> =
        collectDates(text, today).map { it.date }.toSet()

    /** 날짜 뒤 요일을 검사할 때 축약 종료일의 월과 연도도 그대로 사용한다. */
    internal fun datesWithRanges(text:String,today:LocalDate):List<Pair<LocalDate,IntRange>> =
        collectDates(text,today).map { it.date to it.range }

    /** 한 OCR 줄에 나란히 인식된 여러 일정을 분리한다. 기간의 양 끝은 묶어서 유지한다. */
    fun parseAll(text: String, today: LocalDate = LocalDate.now()): List<Found> {
        val hits=collectDates(text,today)
        // '9.1 / 9.9 / 9.15 14:00~17:00'는 같은 시간에 열리는 세 회차다.
        // 날짜 사이에 다른 설명이나 시간이 있으면 공통 시각을 전파하지 않는다.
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
            // 같은 날의 두 근무조는 두 일정. 다른 나라의 시각 병기는 같은 행사이므로 늘리지 않는다.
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
                // 잘라낸 '8, 15'만 다시 읽으면 월 표제가 사라진다. 이미 확인한 날짜를 사용한다.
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

    /** 잘라낸 줄도 문서의 연도를 공유한다. 날짜가 없는 제목의 '2026'도 활용한다. */
    fun referenceDate(text: String, today: LocalDate): LocalDate {
        val relevant=text.lineSequence().filterNot(ScheduleSemantics::nonEvent).joinToString("\n")
        val year = YMD.findAll(relevant).firstOrNull { validDateEnding(relevant,it.range) }?.groupValues?.get(1)?.toIntOrNull()
            ?: MONTH_FIRST.findAll(text).mapNotNull { it.groupValues[3].toIntOrNull() ?: it.groupValues[4].toIntOrNull() }.firstOrNull()
            ?: DAY_FIRST.findAll(text).mapNotNull { it.groupValues[3].toIntOrNull() }.firstOrNull()
            // 2030세대, 전화번호, 상금, 출생연도는 행사 연도가 아니다.
            ?: text.lineSequence().take(8).mapNotNull { line ->
                Regex("^(20\\d{2})(?:년)?(?=\\s|$|[A-Za-z])").find(line.trim())
                    ?.groupValues?.get(1)?.toIntOrNull()
            }.firstOrNull()
            ?: today.year
        return today.withYear(year)
    }

    /** 표기 종류가 섞인 포스터도 놓치지 않되, 긴 표기 안쪽을 날짜로 두 번 세지 않는다. */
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
        // '2 Sep 11:30'에서 Sep 뒤 시각을 날짜로 먼저 소비하지 않는다.
        DAY_FIRST.findAll(text).forEach { m -> addEnglish(m, m.groupValues[2], m.groupValues[1], m.groupValues[3]) }
        MONTH_FIRST.findAll(text).forEach { m ->
            addEnglish(m, m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { m.groupValues[4] })
        }

        YMD.findAll(text).filter { m -> validDateEnding(text,m.range) && occupied.none { overlaps(it,m.range) } }.mapNotNull { m ->
            runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull()?.let { Hit(it, m.range, roleOf(text, m.range.first)) }
        }.forEach { found += it; occupied += it.range }

        // '8.3/8.4'는 두 날짜다. 슬래시를 보고 앞 날짜를 버리거나 '10.3/10.4'를 연도로 읽지 않는다.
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
            // '10.2. 19시'와 '10.2. 19:00'의 시각을 2010년2월19일로 삼지 않는다.
            !validDateEnding(text,m.groups[3]!!.range) ||
                Regex("^[ \\t]*(?:시|:[ \\t]*\\d)").containsMatchIn(text.substring(m.groups[3]!!.range.last+1)) }.forEach { m ->
            runCatching { LocalDate.of(2000+m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt()) }
                .getOrNull()?.let { found += Hit(it,m.range,roleOf(text,m.range.first)); occupied += m.range }
        }

        MD_KO.findAll(text).filterNot { m -> occupied.any { overlaps(it, m.range) } || !validDateEnding(text,m.range) }.mapNotNull { m ->
            monthDay(m.groupValues[1], m.groupValues[2], reference)
                ?.let { Hit(it, m.range, roleOf(text, m.range.first)) }
        }.forEach { found += it; occupied += it.range }

        // '9월21일~10월31(6주)'처럼 기간 끝의 '일'만 생략된 경우. 금액/시각에는 적용하지 않는다.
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

        // '9월: 1, 8, 15'는 각 날짜다. 월 표제와 콜론·쉼표 목록이 모두 있어야 한다.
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

        // '9.7.(월)~27.(일)'처럼 끝 날짜에서 월을 생략한 기간.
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

        // '12월1일, 2일, 3일'은 세 번의 일정이다. 월/연도는 바로 앞 명시 날짜만 상속한다.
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

    /** '2026. 07-09'는 7~9월일 수도 있다. 일/요일 근거 없이 7월 9일로 확정하지 않는다. */
    private fun ambiguousMonthRanges(text: String): List<IntRange> =
        Regex("""(?<!\d)20\d{2}[ \t]*[.년][ \t]*(?:0?[1-9]|1[0-2])[ \t]*[-–—][ \t]*(?:0?[1-9]|1[0-2])(?!\d)""")
            .findAll(text).filter { match ->
                val tail = text.substring(match.range.last + 1)
                !Regex("""^[ \t]*\.?[ \t]*(?:일|[（(](?:[월화수목금토일](?:요일)?|Mon|Tue|Wed|Thu|Fri|Sat|Sun)[）)])""",
                    RegexOption.IGNORE_CASE).containsMatchIn(tail)
            }.map { it.range }.toList()

    private fun validDateEnding(text: String, range: IntRange): Boolean {
        val rest=text.substring(range.last+1)
        // '2.3일차'의 점은 월/일 구분자가 아니다. 인식된 '12.3일차'도 임의 날짜로 만들지 않는다.
        if(Regex("^[ \\t]*일차(?:별|$|[ \\t:：()])").containsMatchIn(rest) ||
            (text[range.last]=='일' && Regex("^차(?:별|$|[ \\t:：()])").containsMatchIn(rest)))return false
        if(text[range.last].isWhitespace() || text[range.last]=='일')return true
        val tail=text.substring(range.last+1)
        if(tail.firstOrNull()?.isDigit()==true)return Regex("^(?:[01]\\d|2[0-3]):[0-5]\\d").containsMatchIn(tail)
        // '2026.09.1P'의 P를 버리고 9월 1일로 확정하면 안 된다.
        if(tail.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' }==true)
            return Regex("^(?:MON|TUE|WED|THU|FRI|SAT|SUN)(?![A-Za-z])",RegexOption.IGNORE_CASE).containsMatchIn(tail)
        // OCR의 '9.3이'를 9월 3일로 확정하지 않는다. '9.3까지' 같은 실제 연결어는 허용한다.
        return tail.firstOrNull() !in '가'..'힣' || Regex("^(?:일|까지|부터|에서|마감|개별(?:공지|통보)|오전|오후|월요일|화요일|수요일|목요일|금요일|토요일|일요일|[월화수목금토일](?=[~〜–—.,\\s-]|$))").containsMatchIn(tail)
    }

    // '5.5시간', '3.5만원', '2.4GB'는 월/일이 아니다. 날짜 뒤의 요일·마감 표현은 유지한다.
    private fun isQuantity(text: String, range: IntRange): Boolean = Regex(
        """^\s*(?:시간|분간|초간|만원|만\s*원|원|점|배|퍼센트|%|[kKmMgGtT][bB]|[cCmM][mM]|[kK][gG])"""
    ).containsMatchIn(text.substring(range.last + 1))

    /**
     * 날짜 앞에 뭐가 붙었는지 본다. '접수 마감: 10.8' 의 10.8 은 행사일이 아니다.
     * 뒤쪽까지 보면 다음 줄 내용에 휘둘려서 앞부분만 본다.
     */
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
        // 시각 범위의 '~' 뒤에 15:00 등이 남으면 날짜 두 개를 잇는 기간이 아니다.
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

    /** 며칠 지난 날짜까지는 올해로 인정 (막 지난 행사 포스터 대응) */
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
