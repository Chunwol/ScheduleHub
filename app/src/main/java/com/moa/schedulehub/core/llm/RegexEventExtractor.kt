package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.min

class RegexEventExtractor : EventExtractor {

    override val name: String = "정규식"

    override suspend fun extract(text: String, today: LocalDate): Result<ExtractedEvent> =
        extract(RecognizedText.ofPlainText(text), today)

    override suspend fun extract(
        recognized: RecognizedText,
        today: LocalDate,
    ): Result<ExtractedEvent> {
        if (recognized.isEmpty) {
            return Result.success(ExtractedEvent(source = ExtractedEvent.Source.REGEX))
        }

        val text = recognized.text
        val found = KoreanDateParser.parse(text, today)

        val title = TitleCleaner.clean(guessTitle(recognized))
        val place = guessPlace(recognized.lines.map { it.text })

        val confidence = when {
            found.start != null && title != null -> 0.6f
            found.start != null -> 0.4f
            else -> 0.1f
        }

        return Result.success(
            ExtractedEvent(
                title = title,
                startAt = found.start,
                endAt = found.end,
                place = place,
                category = CategoryGuesser.guess(text),
                confidence = confidence,
                source = ExtractedEvent.Source.REGEX,
            )
        )
    }

    private fun guessTitle(recognized: RecognizedText): String? {
        if (recognized.lines.any { it.top > 0 }) PosterTitle.guess(recognized)?.let { return it }
        val candidates = recognized.lines
            .take(TITLE_SCAN_LINES)
            .withIndex()
            .filterNot { (_, line) ->
                NOISE.containsMatchIn(line.text) || LABEL_LINE.containsMatchIn(line.text)
            }
            .filter { (_, line) -> line.text.length in 4..40 }
        if (candidates.isEmpty()) return null

        val knowsSize = recognized.lines.any { it.height > 0 }
        if (!knowsSize) {
            return candidates.maxByOrNull { (index, line) -> line.text.length - index * ORDER_PENALTY }
                ?.value?.text
        }
        return candidates.maxByOrNull { (_, line) -> titleScore(recognized, line) }?.value?.text
    }

    private fun titleScore(recognized: RecognizedText, line: TextLine): Float =
        recognized.relativeSize(line) *
            confidenceWeight(recognized, line) *
            LineQuality.readability(line.text)

    private fun confidenceWeight(recognized: RecognizedText, line: TextLine): Float {
        if (recognized.lines.none { it.confidence > 0f }) return 1f
        val ratio = (line.confidence - LOW_CONFIDENCE) / (GOOD_CONFIDENCE - LOW_CONFIDENCE)
        return 0.3f + 0.7f * ratio.coerceIn(0f, 1f)
    }

    private fun guessPlace(lines: List<String>): String? {
        lines.firstNotNullOfOrNull { line ->
            if(Regex("장소\\s*및|장소.*(?:안내|통보|추후|미정)").containsMatchIn(line))return@firstNotNullOfOrNull null
            PLACE_LABEL.find(line)?.let { m ->
                line.substring(m.range.last + 1).trim().takeIf { it.isNotBlank() }
            }
        }?.let { return it }

        return lines.firstOrNull { line ->
            line.length <= 30 &&
                !NOISE.containsMatchIn(line) &&

                !LABEL_LINE.containsMatchIn(line) &&

                PLACE_WORD.findAll(line).any { !it.value.endsWith("기관") }
        }
    }

    private companion object {
        const val TITLE_SCAN_LINES = 8

        const val LOW_CONFIDENCE = 0.45f

        const val GOOD_CONFIDENCE = 0.80f

        const val ORDER_PENALTY = 6

        val NOISE = Regex("""\d{2,4}[-.]\d{3,4}[-.]\d{4}|@|https?://|\d{1,2}\s*[월/.]\s*\d{1,2}|\d{1,2}:\d{2}""")

        val LABEL_LINE = Regex(
            """^\s*(일시|일자|날짜|시간|장소|위치|대상|접수|신청|모집\s*기간|기간|마감|문의|주최|주관|후원|""" +
                """시상|상금|혜택|참가비|인원|정원|방법|내용|비고|기타|date|time|place|venue|contact)\s*[:：]""",
            RegexOption.IGNORE_CASE,
        )
        val PLACE_LABEL = Regex("""(장소|위치|place)(?![가-힣A-Za-z])\s*[:：]?""", RegexOption.IGNORE_CASE)

        val PLACE_WORD = Regex(
            """[가-힣A-Za-z0-9]{2,12}(관|홀|층|호|캠퍼스|강당|센터|광장|운동장|도서관|강의실|세미나실|체육관|극장|라운지|로비)(?![가-힣])""" +
                """|(?<![A-Za-z])(?:Hall|Room)(?![A-Za-z])\s*\d*""",
            RegexOption.IGNORE_CASE,
        )
    }
}

internal fun textLine(text: String, height: Int = 0, top: Int = 0) = TextLine(text, height, top)

interface EventExtractor {

    val name: String

    suspend fun extract(text: String, today: LocalDate = LocalDate.now()): Result<ExtractedEvent>

    suspend fun extract(
        recognized: RecognizedText,
        today: LocalDate = LocalDate.now(),
    ): Result<ExtractedEvent> = extract(recognized.text, today)
}

object CategoryGuesser {

    private val CONTEST = Regex("공모\\s*(?:전|자격|주제|분야|대상)|콘테스트")
    private val COMPETITION = Regex("경진대회|해커톤|대회")
    private val SCHOOL = Regex("특강|세미나|워크숍|워크샵|강연|설명회|컨퍼런스|수강신청|등록금|학사|졸업|장학|계절학기|휴학")
    private val CLUB = Regex("동아리|학회|소모임")
    private val EMPLOYMENT = Regex("취업|채용|인턴|직무|현장실습|기업설명회|커리어")

    fun guess(text: String): Category = when {
        CONTEST.containsMatchIn(text) || (Regex("챌린지|챌린째|챔린지").containsMatchIn(text) &&
            Regex("상금|시상|최우수상").containsMatchIn(text)) -> Category.CONTEST
        COMPETITION.containsMatchIn(text) -> Category.COMPETITION

        EMPLOYMENT.containsMatchIn(text) -> Category.EMPLOYMENT
        SCHOOL.containsMatchIn(text) -> Category.SCHOOL
        CLUB.containsMatchIn(text) -> Category.CLUB
        else -> Category.ETC
    }

    fun resolve(label: String?, text: String): Category =
        Category.parse(label) ?: guess(if (label.isNullOrBlank()) text else "$label\n$text")
}

object TitleCleaner {

    private val LEADING_TAG = Regex("""^\s*[\[\(<【〔《]\s*[^\]\)>】〕》]{1,10}\s*[\]\)>】〕》]\s*""")

    private val DECORATION = Regex("""[★☆✦✧◆◇■□▶▷※♥♡✨🔥📢📌]+""")

    private val WRAPPING_QUOTES = listOf('"' to '"', '\'' to '\'', '“' to '”', '‘' to '’', '<' to '>', '《' to '》')

    private val TRAILING_NOISE = listOf(
        "모집 안내", "참가자 모집 안내", "신청 안내", "행사 안내", "안내문",
        "안내", "포스터", "공고", "공지",
    )

    private const val MIN_KEPT_LENGTH = 2

    fun clean(raw: String?): String? {
        val start = raw?.trim().orEmpty()
        if (start.isEmpty()) return null

        var text = start
        text = keepIfMeaningful(text) { LEADING_TAG.replace(it, "") }
        text = keepIfMeaningful(text) { DECORATION.replace(it, " ") }
        text = keepIfMeaningful(text, ::unwrapQuotes)
        text = keepIfMeaningful(text, ::dropTrailingNoise)
        text = text.replace(WHITESPACE, " ").trim().trim('-', '–', ':', '·', ',')

        return text.trim().ifEmpty { start }
    }

    private fun unwrapQuotes(text: String): String {
        val trimmed = text.trim()
        val pair = WRAPPING_QUOTES.firstOrNull { (open, close) ->
            trimmed.length >= 2 && trimmed.first() == open && trimmed.last() == close
        } ?: return trimmed
        return trimmed.substring(1, trimmed.length - 1).trim().also { _ -> pair }
    }

    private fun dropTrailingNoise(text: String): String {
        var result = text.trim()

        var changed = true
        while (changed) {
            changed = false
            for (noise in TRAILING_NOISE) {
                if (!result.endsWith(noise)) continue
                val head = result.dropLast(noise.length).trimEnd().trimEnd('-', '–', ':', '·', ',')

                val boundary = result.length - noise.length
                val separated = boundary == 0 || !result[boundary - 1].isLetterOrDigit()
                if (separated && head.length >= MIN_KEPT_LENGTH) {
                    result = head
                    changed = true
                    break
                }
            }
        }
        return result
    }

    private fun keepIfMeaningful(text: String, transform: (String) -> String): String {
        val next = transform(text).trim()
        return if (next.length >= MIN_KEPT_LENGTH) next else text
    }

    private val WHITESPACE = Regex("""\s+""")
}

internal object PosterTitle {
    private val money = Regex("상금|\\d[\\d,.]*\\s*(?:만\\s*원|원|만원)")
    private val field = Regex("^(?:공모|모집|참가|접수|지원|응모)?\\s*(?:일정|기간|자격|방법|대상|규모|내용|주제|혜택)$|^문의|^주최|^주관|^후원")
    private val detail = Regex("누구나|지원\\s*가능|참여\\s*가능|개인\\s*또는|팀\\s*모두|만\\s*\\d+\\s*세")
    private val ordinal = Regex("^(?:20\\d{2}\\s*년?\\s*)?(?:제?\\s*\\d+\\s*회)?$")
    private val clockOrDate = Regex("\\d\\s*(?:월|[./])\\s*\\d|\\d\\s*:\\s*\\d")
    private val kind = Regex("공모전|경진대회|콘테스트|페스티벌|광고제|어워드|contest|festival|conference|해커톤|특강|모집|세미나|설명회|토론대회|토크콘서트|봉사자|서포터즈", RegexOption.IGNORE_CASE)

    fun guess(source: RecognizedText): String? {
        val bottom = source.lines.maxOfOrNull { it.top + it.height } ?: return null
        if (bottom <= 0) return null
        val upperCandidates = source.lines.filter { it.top < bottom * .55 && it.height > 0 }
            .filter { it.text.length in 2..70 && eligible(it.text) }
        val bodyHeight=source.lines.filter { it.top>=bottom*.55 }.ifEmpty { source.lines }
            .map { glyphHeight(it) }.filter { it>0 }.sorted().let { it.getOrNull(it.size/2) ?: 1 }

        val footerMinimum=source.lines.filter { eligible(it.text) && it.text.length>=2 }
            .maxOfOrNull(::glyphHeight)?.times(.75) ?: bodyHeight*1.5
        val candidates=if(upperCandidates.any { !ordinal.matches(it.text.trim()) })upperCandidates else
            source.lines.filter { it.height>0 && it.text.length in 2..70 && eligible(it.text) &&
                glyphHeight(it)>=footerMinimum && (kind.containsMatchIn(it.text) ||
                    source.lines.any { name -> kind.containsMatchIn(name.text) && eligible(name.text) &&
                        glyphHeight(name)>=footerMinimum && neighbor(it,name) }) }

        val named=candidates.filter { kind.containsMatchIn(it.text) && glyphHeight(it)>=bodyHeight*1.25 &&
            !Regex("합니다|통해|바랍니다|주세요|누구나|다운로드|운영\\s*사무국").containsMatchIn(it.text) }
        val anchor = (named.ifEmpty { candidates }).filterNot { ordinal.matches(it.text.trim()) }
            .maxByOrNull { score(it) } ?: return null
        val group = mutableListOf(anchor)

        repeat(4) {
            val next = candidates.filter { it !in group && glyphHeight(it) >= glyphHeight(anchor) * .35 &&

                !Regex("[,，?？]|하고|함께\\s*만드|찾습니다|기다립니다").containsMatchIn(it.text) }
                .filter { line -> group.any { neighbor(it, line) && source.lines.none { barrier ->
                    barrier.top>minOf(it.top,line.top) && barrier.top<maxOf(it.top,line.top) && clockOrDate.containsMatchIn(barrier.text)
                } } }
                .minByOrNull { line -> group.minOf { abs(it.top - line.top) } }
            if (next != null && group.sumOf { it.text.length } + next.text.length < 100) group += next
        }
        return group.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
            .joinToString(" ") { it.text }.take(100)
    }

    private fun eligible(text: String): Boolean = !money.containsMatchIn(text) &&
        !field.containsMatchIn(text.trim()) && !detail.containsMatchIn(text) &&
        !clockOrDate.containsMatchIn(text) && !text.contains('@') && !text.contains('#') && !text.contains("http") &&
        LineQuality.readability(text) >= .7f &&

        !(text.count(Char::isDigit) >= 2 && text.count { it in '가'..'힣' } <= 1 &&
            text.length < 9 && !ordinal.matches(text))

    private fun glyphHeight(line: TextLine): Int = if(line.width>0)min(line.height,line.width)else line.height

    private fun score(line: TextLine): Double = glyphHeight(line).toDouble() *
        (if (line.confidence == 0f) 1.0 else line.confidence.coerceAtLeast(.18f).toDouble()) *
        (if (kind.containsMatchIn(line.text)) 1.5 else 1.0)

    private fun neighbor(a: TextLine, b: TextLine): Boolean {

        if(a.width>0 && b.width>0 && abs(a.top+a.height/2-b.top-b.height/2)<=min(a.height,b.height)*.45) {
            val gap=maxOf(a.left,b.left)-min(a.left+a.width,b.left+b.width)
            if(gap in -min(a.width,b.width)/3..maxOf(a.height,b.height))return true
        }
        val upper = if (a.top < b.top) a else b
        val lower = if (a.top < b.top) b else a
        val gap = lower.top - (upper.top + upper.height)
        if (gap < -min(a.height,b.height)*.25 || gap > maxOf(a.height,b.height)*.8) return false
        if (a.width == 0 || b.width == 0) return abs(a.left-b.left) <= maxOf(a.height,b.height)
        val overlap = min(a.left+a.width,b.left+b.width) - maxOf(a.left,b.left)
        return overlap >= min(a.width,b.width)*.45
    }
}

internal object LineQuality {

    fun readability(text: String): Float {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0f

        var score = 1f
        score *= brokenLetterPenalty(trimmed)
        score *= symbolPenalty(trimmed)
        score *= mixedWordPenalty(trimmed)
        score *= repeatedDigitPenalty(trimmed)
        return score.coerceIn(0f, 1f)
    }

    private fun brokenLetterPenalty(text: String): Float {
        val broken = text.count { it in JAMO }
        return when {
            broken == 0 -> 1f
            broken == 1 -> 0.8f
            else -> 0.3f
        }
    }

    private fun symbolPenalty(text: String): Float {
        val meaningful = text.count { it.isLetterOrDigit() || it.isWhitespace() || it in TITLE_PUNCTUATION }
        val ratio = meaningful.toFloat() / text.length
        return when {
            ratio >= 0.9f -> 1f
            ratio >= 0.75f -> 0.7f
            else -> 0.3f
        }
    }

    private fun mixedWordPenalty(text: String): Float {
        val suspicious = text.split(WHITESPACE).count { word ->
            val firstHangul = word.indexOfFirst { it in HANGUL }
            if (firstHangul < 0) return@count false
            val romanAfterHangul = word.drop(firstHangul).any { it in 'A'..'Z' || it in 'a'..'z' }
            if (romanAfterHangul) return@count true

            val romans = word.filter { it in 'A'..'Z' || it in 'a'..'z' }
            romans.length >= 2 && !(romans.all { it.isUpperCase() } || romans.all { it.isLowerCase() })
        }
        return if (suspicious > 0) 0.4f else 1f
    }

    private fun repeatedDigitPenalty(text: String): Float {
        var run = 0
        var longest = 0
        var previous: Char? = null
        text.forEach { c ->
            run = if (c.isDigit() && c == previous) run + 1 else 1
            if (c.isDigit() && run > longest) longest = run
            previous = c
        }
        return if (longest >= 4) 0.3f else 1f
    }

    private val JAMO = 'ㄱ'..'ㅣ'
    private val HANGUL = '가'..'힣'
    private val TITLE_PUNCTUATION = setOf(':', '!', '?', '-', '~', '.', ',', '&', '/', '(', ')', '\'', '"', '·')
    private val WHITESPACE = Regex("""\s+""")
}
