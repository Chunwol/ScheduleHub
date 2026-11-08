package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.time.LocalDate

/** APK에 포함된 GGUF를 CPU에서 실행한다. 네트워크 요청은 하지 않는다. */
class GgufEventExtractor(private val modelManager: LlmModelManager) : ActivityEventExtractor, AutoCloseable {
    override val name = "온디바이스 ${modelManager.model.displayName}"
    private val session = LlamaSession({ modelManager.modelFile.absolutePath })

    override suspend fun warmUp() {
        if (modelManager.isReady()) session.run(null)
    }

    override suspend fun extractActivity(source: RecognizedText, today: LocalDate, diagnostics: ((ModelResponseTrace) -> Unit)?, onProgress: (String) -> Unit, image: ByteArray?): Result<ActivityExtraction> {
        if (source.text.isBlank()) return Result.failure(IllegalArgumentException("분석할 글자가 없습니다"))
        if (!modelManager.isReady()) return Result.failure(IllegalStateException(modelManager.status()))
        return try {
            onProgress("AI 처리 순서를 기다리고 있어요")
            val prompt = GgufPrompt.build(source.text, today, modelManager.model)
            val raw = withTimeout(45_000) { session.run(prompt, onProgress) }
            recordModelTrace(diagnostics,ModelResponseTrace(name,prompt,raw))
            onProgress("AI 결과의 날짜를 원문과 대조하고 있어요")
            val parsed = ActivityExtractor.parse(raw, source, today)
            check(parsed.events.isNotEmpty()) { "원문에서 확인할 수 있는 AI 일정이 없습니다" }
            Result.success(parsed)
        } catch (_: TimeoutCancellationException) {
            Result.failure(IllegalStateException("AI 처리 시간이 길어 초안을 유지했어요"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        } catch (error: LinkageError) {
            Result.failure(IllegalStateException("이 기기에서 AI 실행 파일을 불러오지 못했습니다", error))
        }
    }

    override suspend fun extract(text: String, today: LocalDate): Result<ExtractedEvent> =
        extractActivity(RecognizedText.ofPlainText(text), today, onProgress={}).mapCatching { it.events.first() }

    override fun close() = session.close()
}
