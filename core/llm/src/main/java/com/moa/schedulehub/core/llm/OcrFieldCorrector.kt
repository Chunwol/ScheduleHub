package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText

/** 화면에 자동으로 채울 제목·장소만 다듬는다. OCR 원문과 날짜 분석 입력은 바꾸지 않는다. */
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
        // 직접 입력한 글과 텍스트 문서는 맞춤법 검사 대상으로 삼지 않는다.
        if (!fromImage) return value
        val protected = LINK.findAll(value).map { it.range }.toList()
        return KOREAN_WORD.replace(value) { match ->
            if (protected.any { match.range.first in it }) return@replace match.value
            // 자모를 전부 지우면 'ㅋㅋ', 'ㄱㄴㄷ' 같은 의도한 이름도 망가진다.
            // 같은 원본에서 온전한 표기가 따로 확인된 경우에만 끝 잡글자를 뗀다.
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
                    // '영상공모젠'처럼 붙은 행사명은 허용하지만 '공모젠연구소' 같은 이름은 건드리지 않는다.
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
