package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.gson.Gson
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.time.LocalDate

/**
 * 클라우드 모델(OpenRouter)로 항목을 뽑는다.
 *
 * 기기 안의 모델과 **같은 프롬프트·같은 해석 규칙**을 쓰고, 모델이 답하는 부분만 인터넷으로 바꾼다.
 * 그래서 결과 검증(원문 대조 등)은 기기 안 모델과 똑같이 거친다.
 *
 * 주의: 이 방식을 쓰면 인식한 글(포스터 글자·붙여넣은 텍스트)이 OpenRouter로 전송된다.
 * 포스터 사진은 긴 변 1600px, 약 1MB 이하 JPEG로 줄여 함께 보낸다(모델이 사진을 못 받으면 글만 다시 보낸다).
 * 사용자가 설정에서 직접 골랐을 때만 쓴다.
 *
 * @param apiKey 호출할 때마다 읽는다. 설정에서 바꾸면 바로 반영된다.
 * @param model OpenRouter 모델 이름. 예) openai/gpt-4o-mini
 */
class OpenRouterEventExtractor(
    private val apiKey: () -> String,
    private val model: () -> String,
) : ActivityEventExtractor {

    // 수업에서 한 방식 그대로 Retrofit 객체를 만든다. 연결 15초, 응답 60초까지 기다린다.
    private val api: OpenRouterApi by lazy {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OpenRouterApi::class.java)
    }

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
        image: ByteArray?,
    ): Result<ActivityExtraction> = withContext(Dispatchers.IO) {
        try {
            onProgress("클라우드 AI에 요청하고 있어요")
            val prompt = ActivityExtractor.prompt(source, today)
            val dataUrl = image?.let(::toDataUrl)
            val raw = if (dataUrl == null) ask(prompt) else try {
                ask(prompt + IMAGE_HINT, dataUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 이 모델이 사진을 못 받는 경우 등: 글만으로 다시 시도한다
                ask(prompt)
            }
            recordModelTrace(diagnostics, ModelResponseTrace(name, prompt, raw))
            onProgress("AI 결과를 원문과 대조하고 있어요")
            Result.success(ActivityExtractor.requireUsefulModelResult(ActivityExtractor.parse(raw, source, today, trustSummary = true), source, today))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 채팅 API 한 번 호출해서 답변 글만 돌려준다 */
    private fun ask(prompt: String, imageDataUrl: String? = null): String {
        val key = apiKey().trim()
        check(key.isNotEmpty()) { "OpenRouter API 키를 설정해 주세요" }
        val modelName = model().trim().ifEmpty { DEFAULT_MODEL }

        val request = ChatRequest(
            model = modelName,
            temperature = 0,
            messages = listOf(
                ChatMessage("system", "Answer with the requested JSON only. No explanation."),
                ChatMessage("user", userContent(prompt, imageDataUrl)),
            ),
        )

        // 이미 백그라운드(Dispatchers.IO)에서 실행 중이라 execute()로 바로 기다린다
        val response = api.chat("Bearer $key", request).execute()
        if (!response.isSuccessful) {
            val text = response.errorBody()?.string().orEmpty()
            error("클라우드 AI 오류(${response.code()}): ${errorMessage(text)}")
        }
        val content = response.body()?.choices?.firstOrNull()?.message?.content.orEmpty()
        check(content.isNotBlank()) { "클라우드 AI가 빈 답을 돌려줬어요" }
        return content
    }

    private fun userContent(prompt: String, imageDataUrl: String?): Any =
        if (imageDataUrl == null) prompt else listOf(
            ContentPart(type = "text", text = prompt),
            ContentPart(type = "image_url", imageUrl = ImageUrl(imageDataUrl)),
        )

    /** 긴 변 1600px 이하 JPEG(품질 80)로 줄여 data URL로 만든다 */
    private fun toDataUrl(bytes: ByteArray): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_SIDE * 2) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val scale = MAX_IMAGE_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
        val out = ByteArrayOutputStream()
        var quality = 80
        do {
            out.reset()
            sized.compress(Bitmap.CompressFormat.JPEG, quality, out)
            quality -= 15
        } while (out.size() > MAX_IMAGE_BYTES && quality >= 35)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun errorMessage(body: String): String =
        runCatching { Gson().fromJson(body, ErrorResponse::class.java).error?.message }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: body.take(120)

    companion object {
        const val DEFAULT_MODEL = "openai/gpt-4o-mini"
        private const val BASE_URL = "https://openrouter.ai/api/v1/"
        private const val MAX_IMAGE_SIDE = 1600
        private const val MAX_IMAGE_BYTES = 1_000_000
        private const val IMAGE_HINT = " An image of the same poster is attached. Use it to check dates, times, places and links the text may have misread, but report only what the poster really shows."
    }
}
