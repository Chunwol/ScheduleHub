package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * 모델이 뱉은 글에서 일정 항목을 읽어 낸다.
 *
 * 작은 모델은 형식을 자주 흐트러뜨린다. 실제로 본 것들이다.
 * - ```json 으로 감싸고 여러 줄로 예쁘게 들여쓴 JSON
 * - 마지막 쉼표가 남은 JSON, 값이 비어 있는 칸
 * - 형식 설명을 그대로 베낀 "YYYY-MM-DDTHH:MM"
 * 여기서 걸러 내지 못하면 확인 화면이 빈 값으로 채워지므로, **어떤 입력에도 예외를 던지지 않는다.**
 * 못 읽으면 빈 결과를 주고, 그러면 정규식 결과가 그대로 남는다.
 */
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

    /**
     * 글 속에서 **괄호 짝이 맞는 첫 JSON 덩어리**를 잘라 낸다.
     *
     * 예전에는 첫 `{` 와 마지막 `}` 사이를 잘랐는데, 모델이 설명을 덧붙이며 중괄호를 한 번 더 쓰면
     * 엉뚱한 곳까지 물고 들어와 통째로 파싱에 실패했다. 문자열 안의 괄호는 세지 않는다.
     */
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
        // 답이 토큰 한도에 걸려 잘린 경우다. 열려 있는 따옴표와 괄호를 닫아 주면 앞부분은 건질 수 있다
        if (depth <= 0) return null
        val closed = text.substring(start).trimEnd().trimEnd(',') +
            (if (inString) "\"" else "") + "}".repeat(depth)
        return cleanUp(closed)
    }

    /** 마지막 쉼표와 굽은 따옴표를 손봐 준다. 둘 다 모델이 자주 만드는 형태다 */
    private fun cleanUp(json: String): String = json
        .replace('“', '"').replace('”', '"')
        .replace(TRAILING_COMMA, "$1")

    private val TRAILING_COMMA = Regex(""",\s*([}\]])""")

    private fun JSONObject.text(key: String): String? =
        optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    /**
     * 날짜와 시각. 시각을 모르면 자정으로 둔다(앱 전체에서 "시간 모름" 의 표시다).
     * 형식 설명을 그대로 베껴 온 경우는 값이 아니므로 버린다.
     */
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
