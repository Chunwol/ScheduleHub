package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import org.json.JSONObject

object LlmPrompt {

    const val MAX_SOURCE_CHARS = 700

    private val WORTH_KEEPING = Regex(
        """\d{1,2}\s*[월/.\-]\s*\d{1,2}|\d{1,2}\s*:\s*\d{2}|\d{1,2}\s*시|장소|위치|일시|기간|마감|접수|신청|https?://|www\.""",
    )

    private val EXAMPLE_INPUT = """
        제3회 창업 아이디어 경진대회
        일시: 2026.5.20(수) 오후 3시
        장소: 학생회관 대강당
        접수 마감: 2026.5.10
        대상: 재학생 누구나
    """.trimIndent()

    private const val EXAMPLE_OUTPUT =
        """{"title":"제3회 창업 아이디어 경진대회","startAt":"2026-05-20T15:00",""" +
            """"endAt":"","place":"학생회관 대강당","category":"공모전",""" +
            """"summary":"재학생 누구나 참가할 수 있고 5월 10일까지 접수한다."}"""

    fun build(text: String, today: LocalDate): String = """
        Convert Korean poster text into one JSON object. Output only JSON.
        Today is ${today.format(DateTimeFormatter.ISO_DATE)}. A date with no year means the next one that has not passed.
        startAt is the event date, not the application deadline. Use "" for anything not found.
        Copy place and title exactly as written; do not shorten them.
        category is one of 공모전, 특강, 학사, 동아리, 취업, 봉사, 문화, 기타.
        summary is one short Korean sentence about who can join and what they get.

        Example input:
        $EXAMPLE_INPUT

        Example output:
        $EXAMPLE_OUTPUT

        Input:
        ${trimSource(text)}

        Output:
    """.trimIndent()

    fun trimSource(text: String, limit: Int = MAX_SOURCE_CHARS): String {
        if (text.length <= limit) return text

        val lines = text.lines()
        val keep = sortedSetOf<Int>()
        var used = 0

        lines.forEachIndexed { index, line ->
            if (!WORTH_KEEPING.containsMatchIn(line)) return@forEachIndexed
            if (used + line.length + 1 > limit) return@forEachIndexed
            keep += index
            used += line.length + 1
        }

        lines.forEachIndexed { index, line ->
            if (index in keep) return@forEachIndexed
            if (used + line.length + 1 > limit) return@forEachIndexed
            keep += index
            used += line.length + 1
        }

        return keep.joinToString("\n") { lines[it] }.ifBlank { text.take(limit) }
    }
}

internal object SchedulePromptText {
    fun select(source: RecognizedText, today: LocalDate, limit: Int = 650): String {
        require(limit >= 0)
        if (source.text.length <= limit) return source.text
        val snippets = ScheduleLayout.lines(source,today)
            .map { ScheduleSentenceEvidence.expand(it, source, today) }
        val selected = sortedMapOf<Int, String>()
        fun add(index: Int) {
            val text = snippets[index]
            if (text.isBlank() || selected.values.any { text in it }) return
            val candidate = selected.toMutableMap().apply { put(index, text) }.toSortedMap()
            if (candidate.values.joinToString("\n---\n").length <= limit) selected[index] = text
        }

        snippets.indices.filter { KoreanDateParser.mentionedDates(snippets[it], today).isNotEmpty() }
            .forEach(::add)

        snippets.indices.filter { it < 3 || Regex("장소|위치").containsMatchIn(snippets[it]) }.forEach(::add)
        return selected.values.joinToString("\n---\n").ifBlank { LlmPrompt.trimSource(source.text, limit) }
    }
}

object LlmJsonParser {

    private val PLACEHOLDER = Regex("""^[YMDHMSyyyy\-/:.T\s]*$""")

    private val DATE_TIME_FORMATS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy.MM.dd HH:mm",
        "yyyy/MM/dd HH:mm",
    ).map { DateTimeFormatter.ofPattern(it.replace("yyyy", "uuuu")).withResolverStyle(ResolverStyle.STRICT) }

    private val DATE_FORMATS = listOf("yyyy-MM-dd", "yyyy.MM.dd", "yyyy/MM/dd")
        .map { DateTimeFormatter.ofPattern(it.replace("yyyy", "uuuu")).withResolverStyle(ResolverStyle.STRICT) }

    fun parse(raw: String, sourceText: String = ""): ExtractedEvent {
        val json = extractObject(raw) ?: return empty()
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return empty()

        return ExtractedEvent(
            title = obj.text("title"),
            startAt = obj.text("startAt")?.let(::parseDateTime),
            endAt = obj.text("endAt")?.let(::parseDateTime),
            place = obj.text("place"),
            category = CategoryGuesser.resolve(obj.text("category"), sourceText),
            summary = obj.text("summary"),
            confidence = 0.7f,
            source = ExtractedEvent.Source.LLM,
        )
    }

    private fun empty() = ExtractedEvent(source = ExtractedEvent.Source.LLM)

    internal fun extractObject(raw: String): String? {
        val text = raw.replace("```json", " ").replace("```", " ")
        val start = text.indexOf('{')
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val c = text[index]
            when {
                escaped -> escaped = false
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return cleanUp(text.substring(start, index + 1))
                }
            }
        }

        if (depth <= 0) return null
        val closed = text.substring(start).trimEnd().trimEnd(',') +
            (if (inString) "\"" else "") + "}".repeat(depth)
        return cleanUp(closed)
    }

    private fun cleanUp(json: String): String = json
        .replace('“', '"').replace('”', '"')
        .replace(TRAILING_COMMA, "$1")

    private val TRAILING_COMMA = Regex(""",\s*([}\]])""")

    private fun JSONObject.text(key: String): String? =
        optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    internal fun parseDateTime(value: String): LocalDateTime? {
        val text = value.trim().removeSuffix("Z")
        if (text.isEmpty() || PLACEHOLDER.matches(text)) return null

        DATE_TIME_FORMATS.forEach { format ->
            runCatching { return LocalDateTime.parse(text, format) }
        }
        DATE_FORMATS.forEach { format ->
            runCatching { return LocalDate.parse(text, format).atStartOfDay() }
        }
        return null
    }
}

data class ModelResponseTrace(val model: String, val prompt: String, val response: String)

internal fun recordModelTrace(observer: ((ModelResponseTrace) -> Unit)?, trace: ModelResponseTrace) {

    if (observer != null) runCatching { observer(trace) }
}

interface ActivityEventExtractor : EventExtractor {
    suspend fun warmUp() {}

    suspend fun extractActivity(
        source: RecognizedText,
        today: LocalDate = LocalDate.now(),
        diagnostics: ((ModelResponseTrace) -> Unit)? = null,
        onProgress: (String) -> Unit = {},

        image: ByteArray? = null,
    ): Result<ActivityExtraction>
}
