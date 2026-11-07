package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * 클라우드 모델(OpenRouter)로 항목을 뽑는다.
 *
 * 기기 안의 모델과 **같은 프롬프트·같은 해석 규칙**을 쓰고, 모델이 답하는 부분만 인터넷으로 바꾼다.
 * 그래서 결과 검증(원문 대조 등)은 기기 안 모델과 똑같이 거친다.
 *
 * 주의: 이 방식을 쓰면 인식한 글(포스터 글자·붙여넣은 텍스트)이 OpenRouter로 전송된다.
 * 사진 원본은 보내지 않는다. 사용자가 설정에서 직접 골랐을 때만 쓴다.
 *
 * @param apiKey 호출할 때마다 읽는다. 설정에서 바꾸면 바로 반영된다.
 * @param model OpenRouter 모델 이름. 예) openai/gpt-4o-mini
 */
class OpenRouterEventExtractor(
    private val apiKey: () -> String,
    private val model: () -> String,
) : ActivityEventExtractor {

    override val name: String get() = "클라우드 ${model()}"

    override suspend fun extract(text: String, today: LocalDate): Result<ExtractedEvent> =
        withContext(Dispatchers.IO) {
            if (text.isBlank()) return@withContext Result.success(ExtractedEvent(source = ExtractedEvent.Source.LLM))
            runCatching { LlmJsonParser.parse(ask(LlmPrompt.build(text, today)), text) }
                .onFailure { if (it is CancellationException) throw it }
        }

    override suspend fun extractActivity(
        source: RecognizedText,
        today: LocalDate,
        diagnostics: ((ModelResponseTrace) -> Unit)?,
        onProgress: (String) -> Unit,
    ): Result<ActivityExtraction> = withContext(Dispatchers.IO) {
        try {
            onProgress("클라우드 AI에 요청하고 있어요")
            val prompt = ActivityExtractor.prompt(source, today)
            val raw = ask(prompt)
            recordModelTrace(diagnostics, ModelResponseTrace(name, prompt, raw))
            onProgress("AI 결과를 원문과 대조하고 있어요")
            Result.success(ActivityExtractor.requireUsefulModelResult(ActivityExtractor.parse(raw, source, today), source, today))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 채팅 API 한 번 호출해서 답변 글만 돌려준다 */
    private fun ask(prompt: String): String {
        val key = apiKey().trim()
        check(key.isNotEmpty()) { "OpenRouter API 키를 설정해 주세요" }
        val modelName = model().trim().ifEmpty { DEFAULT_MODEL }

        val body = JSONObject()
            .put("model", modelName)
            .put("temperature", 0)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Answer with the requested JSON only. No explanation."))
                    .put(JSONObject().put("role", "user").put("content", prompt))
            )

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "클라우드 AI 오류($code): ${errorMessage(text)}" }
            val content = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
            check(content.isNotBlank()) { "클라우드 AI가 빈 답을 돌려줬어요" }
            return content
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault(body.take(120))

    companion object {
        const val DEFAULT_MODEL = "openai/gpt-4o-mini"
        private const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
    }
}
