package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventRules
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 빠른 추출(정규식)과 모델 추출 결과를 칸별로 합친다.
 *
 * 모델은 **원문에 없는 값을 지어낸다.** 에뮬레이터에서 실제로 본 것들이다.
 * - 장소를 "공학관 3층 세미나실" 에서 "공학관 세미나실" 로 줄여 버렸다 (3층이 사라짐)
 * - 분류를 "교내앱 개발 경진대회" 라고 답했다 (목록에 없는 값)
 * 그대로 받아 쓰면 정규식이 맞게 읽은 값을 모델이 덮어써서 오히려 나빠진다.
 *
 * 그래서 **모델 값은 원문에 근거가 있을 때만 받는다.** 근거가 없으면 정규식 값을 그대로 둔다.
 * 사용자가 어차피 확인 화면에서 고칠 수 있지만, 고칠 일을 줄이는 게 이 앱의 존재 이유다.
 */
object ExtractionMerger {

    /** 모델 값이 원문의 어느 줄과 이만큼 닮았으면 근거가 있다고 본다 */
    const val GROUNDING_THRESHOLD = 0.75

    fun merge(
        quick: ExtractedEvent,
        smart: ExtractedEvent,
        source: RecognizedText,
        today: LocalDate,
    ): ExtractedEvent {
        val text = source.text
        val lines = source.lines.map { it.text }
        val mentioned = KoreanDateParser.mentionedDates(text, today)

        val reference = KoreanDateParser.referenceDate(text,today)
        val evidence = source.lines.flatMap { KoreanDateParser.parseAll(it.text,reference) }
        fun groundedTime(value: LocalDateTime?): LocalDateTime? {
            if(value==null || value.toLocalDate() !in mentioned)return null
            val candidates=evidence.flatMap { listOfNotNull(it.start,it.end) }.filter { it.toLocalDate()==value.toLocalDate() }
            return candidates.firstOrNull { it==value } ?: candidates.firstOrNull() ?: value.toLocalDate().atStartOfDay()
        }
        val groundedSmart=smart.copy(startAt=groundedTime(smart.startAt),endAt=groundedTime(smart.endAt))
        val start = mergeStart(quick, groundedSmart, mentioned)
        val end = mergeEnd(quick, groundedSmart, mentioned, start)
        val title = TitleCleaner.clean(pickTitle(quick.title, smart.title, source))
        val place = mergePlace(quick.place, smart.place, lines)
        val category = mergeCategory(quick.category, smart.category)
        val summary = cleanSummary(smart.summary, title, text)

        val usedSmart = listOf(
            start != null && start == smart.startAt,
            title != null && title == TitleCleaner.clean(smart.title),
            place != null && place == smart.place,
            summary != null,
        ).count { it }

        return ExtractedEvent(
            title = title,
            startAt = start,
            endAt = end,
            place = place,
            category = category,
            link = quick.link ?: smart.link?.takeIf { it in text },
            summary = summary,
            confidence = if (usedSmart > 0) 0.6f + 0.1f * usedSmart else quick.confidence,
            source = if (usedSmart > 0) ExtractedEvent.Source.LLM else quick.source,
        )
    }

    /**
     * 모델이 답한 날짜는 원문에 적힌 날짜 가운데 하나여야 한다.
     * 원문에 날짜가 하나도 없으면 모델이 지어낸 것이므로 무조건 버린다.
     *
     * 시각은 정규식 쪽을 더 믿는다. 정규식은 원문에서 그대로 읽어 온 값이고,
     * 모델은 같은 날짜에 엉뚱한 시각을 붙이는 일이 있다.
     */
    private fun mergeStart(
        quick: ExtractedEvent,
        smart: ExtractedEvent,
        mentioned: Set<LocalDate>,
    ): LocalDateTime? {
        val smartStart = smart.startAt?.takeIf { it.toLocalDate() in mentioned } ?: return quick.startAt
        val quickStart = quick.startAt ?: return smartStart

        if (quickStart.toLocalDate() != smartStart.toLocalDate()) return smartStart
        // 같은 날이면 원문에서 읽은 시각을 살린다. 모델이 시각을 모를 때(자정) 도 마찬가지다
        return if (quickStart.toLocalTime() != LocalTime.MIDNIGHT) quickStart else smartStart
    }

    /** 종료는 시작보다 뒤여야 하고, 시작과 마찬가지로 원문에 적힌 날짜여야 한다 */
    private fun mergeEnd(
        quick: ExtractedEvent,
        smart: ExtractedEvent,
        mentioned: Set<LocalDate>,
        start: LocalDateTime?,
    ): LocalDateTime? {
        val candidate = smart.endAt?.takeIf { it.toLocalDate() in mentioned } ?: quick.endAt
        return candidate?.takeIf { start == null || it.isAfter(start) }
    }

    /**
     * 장소는 **덜 자세한 쪽으로 바꾸지 않는다.**
     * 모델이 "공학관 3층 세미나실" 을 "공학관 세미나실" 로 줄여 놓는 일이 실제로 있었다.
     */
    private fun mergePlace(quick: String?, smart: String?, lines: List<String>): String? {
        val quickPlace = quick?.trim()?.ifBlank { null }
        val smartPlace = smart?.trim()?.ifBlank { null } ?: return quickPlace
        if (quickPlace == null) return smartPlace.takeIf { isGrounded(it, lines) }
        if (!isGrounded(smartPlace, lines)) return quickPlace

        // 모델 값이 정규식 값 안에 통째로 들어 있으면 정보를 덜어 낸 것이다
        val shortened = EventRules.normalizeTitle(smartPlace) in EventRules.normalizeTitle(quickPlace)
        return if (shortened) quickPlace else smartPlace
    }

    /**
     * 제목도 근거가 있어야 받는다. 둘 다 근거가 있으면 원문에 더 온전히 들어 있는 쪽을 고른다.
     * OCR 이 띄어쓰기를 흘리는 일이 잦아서 비교는 띄어쓰기를 지우고 한다.
     */
    private fun pickTitle(quick: String?, smart: String?, source: RecognizedText): String? {
        val quickText = quick?.trim()?.ifBlank { null }
        val smartText = smart?.trim()?.ifBlank { null } ?: return quickText
        val smartScore = coverage(smartText, source.lines.map { it.text })
        if (smartScore < TITLE_COVERAGE_FLOOR) return quickText
        if (quickText == null) return smartText

        val quickNormalized = EventRules.normalizeTitle(quickText)
        val smartNormalized = EventRules.normalizeTitle(smartText)
        val expandsQuick = quickNormalized.isNotEmpty() && quickNormalized in smartNormalized
        val quickIsGeneric = GENERIC_TITLE.matches(quickText.trim())
        val matchingConfidence = source.lines
            .filter { EventRules.titleSimilarity(quickText, it.text) >= 0.3 }
            .maxOfOrNull { it.confidence }
            ?: source.lines.map { it.confidence }.filter { it > 0f }.average().toFloat()
        val quickLooksBroken = LineQuality.readability(quickText) < TITLE_READABILITY_FLOOR ||
            (matchingConfidence > 0f && matchingConfidence < TITLE_CONFIDENCE_FLOOR)

        // 둘 다 원문에 그대로 있으면 기존 코드는 늘 모델을 골랐다. 작은 모델은 그때 행사명보다
        // 주최 기관명을 고르는 일이 많았다. 모델은 제목을 더 온전히 확장했거나, OCR 제목이 실제로
        // 깨져 있을 때만 사용한다.
        return if (expandsQuick || quickIsGeneric || quickLooksBroken) smartText else quickText
    }

    /** 목록에 없는 분류는 CategoryGuesser 가 이미 낱말로 되돌린다. 여기서는 기타로 후퇴하는 것만 막는다 */
    private fun mergeCategory(quick: Category, smart: Category): Category =
        if (smart == Category.ETC && quick != Category.ETC) quick else smart

    /**
     * 요약은 메모 칸 초안이다. 제목을 그대로 옮겨 적었거나 원문을 통째로 베낀 것이면 쓸모가 없다.
     * 너무 길면 목록에서 읽기 힘들어 문장 경계에서 자른다.
     */
    private fun cleanSummary(summary: String?, title: String?, source: String): String? {
        val text = summary?.trim()?.replace(SPACES, " ")?.ifBlank { null } ?: return null
        if (title != null && EventRules.normalizeTitle(text) == EventRules.normalizeTitle(title)) return null

        val normalizedSource = EventRules.normalizeTitle(source)
        val normalized = EventRules.normalizeTitle(text)
        if (normalizedSource.isNotEmpty() && normalized.length > normalizedSource.length * 0.8) return null
        // 그럴듯한 새로운 설명 대신 원문에서 확인할 수 있는 문장만 메모에 넣는다.
        if (normalized !in normalizedSource) return null

        return trimToLength(text, MAX_SUMMARY_LENGTH)
    }

    private fun trimToLength(text: String, max: Int): String {
        if (text.length <= max) return text
        val head = text.take(max)
        val cut = head.lastIndexOfAny(charArrayOf('.', '!', '?', ' ', ',', '·'))
        return (if (cut > max / 2) head.take(cut) else head).trimEnd() + "…"
    }

    /** 원문 어딘가에 그대로 있거나, 한 줄과 충분히 닮았으면 근거가 있다고 본다 */
    private fun isGrounded(value: String, lines: List<String>): Boolean {
        val normalized = EventRules.normalizeTitle(value)
        if (normalized.isEmpty()) return false
        val joined = EventRules.normalizeTitle(lines.joinToString(" "))
        if (normalized in joined) return true
        return lines.any { EventRules.titleSimilarity(value, it) >= GROUNDING_THRESHOLD }
    }

    /** 원문에 얼마나 온전히 들어 있는지. 그대로 있으면 1.0 */
    private fun coverage(value: String, lines: List<String>): Double {
        val normalized = EventRules.normalizeTitle(value)
        if (normalized.isEmpty()) return 0.0
        val joined = EventRules.normalizeTitle(lines.joinToString(" "))
        if (normalized in joined) return 1.0
        val words=value.split(SPACES).map(EventRules::normalizeTitle).filter { it.length>=2 }
        if(words.size>=2 && words.all { it in joined }) return .9
        return lines.maxOfOrNull { EventRules.titleSimilarity(value, it) } ?: 0.0
    }

    private const val MAX_SUMMARY_LENGTH = 120
    private const val TITLE_COVERAGE_FLOOR = 0.75
    private const val TITLE_READABILITY_FLOOR = 0.9f
    private const val TITLE_CONFIDENCE_FLOOR = 0.30f
    private val GENERIC_TITLE = Regex("""(모집|안내|공지|행사|프로그램|참가자|신청|공모전|경진대회|콘테스트)(\s*(안내|모집))?""")
    private val SPACES = Regex("""\s+""")
}
