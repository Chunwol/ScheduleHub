package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventRules
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

object ExtractionMerger {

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

    private fun mergeStart(
        quick: ExtractedEvent,
        smart: ExtractedEvent,
        mentioned: Set<LocalDate>,
    ): LocalDateTime? {
        val smartStart = smart.startAt?.takeIf { it.toLocalDate() in mentioned } ?: return quick.startAt
        val quickStart = quick.startAt ?: return smartStart

        if (quickStart.toLocalDate() != smartStart.toLocalDate()) return smartStart

        return if (quickStart.toLocalTime() != LocalTime.MIDNIGHT) quickStart else smartStart
    }

    private fun mergeEnd(
        quick: ExtractedEvent,
        smart: ExtractedEvent,
        mentioned: Set<LocalDate>,
        start: LocalDateTime?,
    ): LocalDateTime? {
        val candidate = smart.endAt?.takeIf { it.toLocalDate() in mentioned } ?: quick.endAt
        return candidate?.takeIf { start == null || it.isAfter(start) }
    }

    private fun mergePlace(quick: String?, smart: String?, lines: List<String>): String? {
        val quickPlace = quick?.trim()?.ifBlank { null }
        val smartPlace = smart?.trim()?.ifBlank { null } ?: return quickPlace
        if (quickPlace == null) return smartPlace.takeIf { isGrounded(it, lines) }
        if (!isGrounded(smartPlace, lines)) return quickPlace

        val shortened = EventRules.normalizeTitle(smartPlace) in EventRules.normalizeTitle(quickPlace)
        return if (shortened) quickPlace else smartPlace
    }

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

        return if (expandsQuick || quickIsGeneric || quickLooksBroken) smartText else quickText
    }

    private fun mergeCategory(quick: Category, smart: Category): Category =
        if (smart == Category.ETC && quick != Category.ETC) quick else smart

    private fun cleanSummary(summary: String?, title: String?, source: String): String? {
        val text = summary?.trim()?.replace(SPACES, " ")?.ifBlank { null } ?: return null
        if (title != null && EventRules.normalizeTitle(text) == EventRules.normalizeTitle(title)) return null

        val normalizedSource = EventRules.normalizeTitle(source)
        val normalized = EventRules.normalizeTitle(text)
        if (normalizedSource.isNotEmpty() && normalized.length > normalizedSource.length * 0.8) return null

        if (normalized !in normalizedSource) return null

        return trimToLength(text, MAX_SUMMARY_LENGTH)
    }

    private fun trimToLength(text: String, max: Int): String {
        if (text.length <= max) return text
        val head = text.take(max)
        val cut = head.lastIndexOfAny(charArrayOf('.', '!', '?', ' ', ',', '·'))
        return (if (cut > max / 2) head.take(cut) else head).trimEnd() + "…"
    }

    private fun isGrounded(value: String, lines: List<String>): Boolean {
        val normalized = EventRules.normalizeTitle(value)
        if (normalized.isEmpty()) return false
        val joined = EventRules.normalizeTitle(lines.joinToString(" "))
        if (normalized in joined) return true
        return lines.any { EventRules.titleSimilarity(value, it) >= GROUNDING_THRESHOLD }
    }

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
