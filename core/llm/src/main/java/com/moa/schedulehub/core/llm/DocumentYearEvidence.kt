package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** 연도 머리말의 OCR 후보를 본문의 여러 요일로 대조한다. 현재 연도를 정답으로 가정하지 않는다. */
internal object DocumentYearEvidence {
    private val yearOnly = Regex("^(20\\d{2})(년)?$")

    fun resolve(source: RecognizedText, today: LocalDate): RecognizedText {
        val headings = source.lines.take(8).filter { yearOnly.matches(it.text.trim()) && it.width > 0 }
        if (headings.size != 1) return source
        val heading = headings.single()
        val old = yearOnly.matchEntire(heading.text.trim())!!.groupValues[1].toInt()
        // 원래 읽기가 충분히 확실하거나 본문에 완전한 연월일이 있으면 이 보조 경로를 쓰지 않는다.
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
        // 다른 인식 후보도 같은 요일을 만족한다면 연도를 확정하지 않는다.
        if (alternatives.any { it != numeric && observations(it).let { checks -> checks.size >= 3 && checks.all { c -> c.agrees } } }) return source
        val suffix = if (heading.text.trim().endsWith("년")) "년" else ""
        return source.copy(lines = source.lines.map { line -> if (line !== heading) line else line.copy(
            text = "$numeric$suffix", alternatives = (listOf(line.text) + line.alternatives).distinct()) },
            sourceTexts = source.sourceTexts.ifEmpty { listOf(source.text) })
    }
}
