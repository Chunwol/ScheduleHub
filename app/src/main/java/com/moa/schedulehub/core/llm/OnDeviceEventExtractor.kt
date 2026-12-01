package com.moa.schedulehub.core.llm

import com.moa.schedulehub.BuildConfig

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.moa.schedulehub.core.model.ExtractedEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 기기 안에서 도는 소형 언어모델로 항목을 뽑는다. MediaPipe LLM Inference 사용.
 *
 * 통신하지 않는다. 포스터 내용이 기기 밖으로 나가지 않고 호출 제한도 없다.
 *
 * 모델 파일이 아직 설치되지 않았으면 실패를 돌려준다. 그러면 확인 화면이 정규식 결과를
 * 그대로 쓰므로 앱은 멈추지 않는다.
 */
class OnDeviceEventExtractor(
    private val context: Context,
    private val modelManager: LlmModelManager,
    private val layoutPromptExperiment: Boolean = false,
    private val labelLinkExperiment: Boolean = false,
    private val compactLabelIds: Boolean = false,
) : ActivityEventExtractor {

    override val name: String = "온디바이스 ${modelManager.model.displayName}"

    private val backendPolicy = LlmBackendPolicy(context)

    /** 모델 로딩이 무거워서 한 번 만들어 두고 재사용한다 */
    @Volatile
    private var engine: LlmInference? = null

    /**
     * 엔진을 만들다 실패한 적이 있는지.
     *
     * 실패하는 기기에서는 매번 몇 초씩 붙잡고 있다가 또 실패한다. 한 번 실패했으면
     * 그 프로세스에서는 바로 포기하고 정규식 결과를 쓰게 한다.
     */
    @Volatile
    private var engineBroken = false

    /**
     * 생성은 한 번에 하나씩만. 같은 엔진에 세션을 겹쳐 돌리면 네이티브 쪽에서 무슨 일이 날지 모른다.
     * 예열과 추출이 서로를 기다리는 일이 없도록 잠금은 이 하나만 쓴다.
     */
    private val lock = Mutex()

    override suspend fun extract(text: String, today: LocalDate): Result<ExtractedEvent> =
        withContext(Dispatchers.IO) {
            if (text.isBlank()) {
                return@withContext Result.success(ExtractedEvent(source = ExtractedEvent.Source.LLM))
            }
            if (!modelManager.isReady()) {
                return@withContext Result.failure(
                    IllegalStateException("모델 파일 없음: ${modelManager.status()}")
                )
            }
            if (engineBroken) {
                return@withContext Result.failure(IllegalStateException("이 기기에서 모델을 올리지 못했습니다"))
            }

            runCatching {
                val llm = obtainEngine()
                val prompt = LlmPrompt.build(text, today)
                val startedAt = System.currentTimeMillis()
                val raw = lock.withLock { generate(llm, prompt) }
                Log.d(TAG, "생성 ${System.currentTimeMillis() - startedAt}ms")
                LlmJsonParser.parse(raw, text)
            }.recoverCatching { e ->
                if (e is TimeoutCancellationException) {
                    // 비동기 취소를 요청하고 종료 콜백 전에는 세션을 닫지 않는다.
                    Log.w(TAG, "생성이 ${GENERATION_TIMEOUT_MS}ms 안에 끝나지 않음")
                    throw IllegalStateException("모델 응답이 너무 오래 걸립니다")
                }
                throw e
            }.onFailure { if(it is CancellationException)throw it }
        }

    /** 모델을 미리 올려 둔다. 첫 추출 때 기다리는 시간을 줄이려고 쓴다 */
    override suspend fun extractActivity(
        source: com.moa.schedulehub.core.model.RecognizedText,
        today: LocalDate,
        diagnostics: ((ModelResponseTrace) -> Unit)?,
        onProgress: (String) -> Unit,
        image: ByteArray?,
    ): Result<ActivityExtraction> = withContext(Dispatchers.IO) {
        if (!modelManager.isReady() || engineBroken) return@withContext Result.failure(IllegalStateException("기기 내 모델을 준비하지 못했습니다"))
        try {
            check(!layoutPromptExperiment || !labelLinkExperiment)
            check(!compactLabelIds || labelLinkExperiment)
            val labelPlan=if(labelLinkExperiment)GroundedLabelSelection.prepare(source,today)else null
            if(labelPlan!=null && labelPlan.queries.isEmpty())return@withContext Result.failure(IllegalStateException("연결을 비교할 원문 후보가 없습니다"))
            onProgress("기기 안의 AI 모델을 준비하고 있어요")
            val llm = obtainEngine()
            onProgress("AI 처리 순서를 기다리고 있어요")
            val prompt = labelPlan?.let { if(compactLabelIds)it.compactPrompt()else it.prompt() }
                ?: if(layoutPromptExperiment)LayoutActivityPrompt.build(source,today)else ActivityExtractor.prompt(source,today)
            val raw = lock.withLock {
                onProgress("AI가 일정 이름과 내용을 확인하고 있어요")
                generate(llm,prompt,onProgress)
            }
            recordModelTrace(diagnostics,ModelResponseTrace(name,prompt,raw))
            onProgress("AI 결과를 원문과 대조하고 있어요")
            if(labelPlan!=null) {
                val annotated=if(compactLabelIds)labelPlan.parseCompact(raw)else labelPlan.parse(raw)
                check(annotated.scheduleLabelLinks.size>labelPlan.source.scheduleLabelLinks.size) { "AI가 분명한 원문 연결을 선택하지 못했습니다" }
                val before=ActivityExtractor.quick(labelPlan.source,today)
                val after=ActivityExtractor.quick(annotated,today)
                check(GroundedLabelSelection.preservesWindows(before,after)) { "표제 연결이 원문의 날짜·시각 또는 항목 수를 변경해 적용하지 않았습니다" }
                return@withContext Result.success(after)
            }
            Result.success(ActivityExtractor.requireUsefulModelResult(ActivityExtractor.parse(raw,source,today),source,today))
        } catch(e: TimeoutCancellationException) { Result.failure(IllegalStateException("AI 처리 시간이 길어 초안을 먼저 표시합니다",e)) }
        catch(e: CancellationException) { throw e }
        catch(e: Exception) { Result.failure(e) }
    }

    override suspend fun warmUp() {
        if (!modelManager.isReady() || engineBroken) return
        withContext(Dispatchers.IO) { runCatching { obtainEngine() } }
    }

    /**
     * 요청마다 새 세션을 쓴다. 앞 요청의 대화가 남아 있으면 다음 답이 흔들린다.
     *
     * 기본 설정은 창의적으로 답하라고 무작위로 뽑는다(topK 40, temperature 0.8).
     * 우리는 정해진 형식만 받으면 되므로 확률이 가장 높은 것만 고르게 한다.
     * 형식이 안정될 뿐 아니라 같은 포스터면 항상 같은 결과가 나온다.
     */
    private suspend fun generate(llm: LlmInference, prompt: String, onProgress:(String)->Unit={}): String {
        check(!engineBroken) { "이전 AI 요청이 아직 종료되지 않았습니다. 초안을 사용해 주세요" }
        val options = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(1)
            .setTemperature(0f)
            .build()
        val session=LlmInferenceSession.createFromOptions(llm, options)
        return AsyncGeneration.run(GENERATION_TIMEOUT_MS,
            start={ complete ->
            session.addQueryChunk(prompt)
                var characters=0
                var notifiedAt=System.nanoTime()
                val future=session.generateResponseAsync { chunk, _ ->
                    characters+=chunk.length
                    val now=System.nanoTime()
                    if(now-notifiedAt>=1_000_000_000L) {
                        notifiedAt=now
                        runCatching { onProgress("AI 분석 중 · 응답 ${characters}자 생성") }
                    }
                }
                future.addListener({ complete(runCatching { future.get() }) }, { it.run() })
            },
            cancel={ session.cancelGenerateResponseAsync() },
            close={ session.close() },
            quarantine={ engineBroken=true },
        )
    }

    private suspend fun obtainEngine(): LlmInference {
        engine?.let { return it }
        return lock.withLock {
            check(!engineBroken) { "이 기기에서 모델을 올리지 못했습니다" }
            engine ?: run {
                val startedAt = System.currentTimeMillis()
                val backend = backendPolicy.choose()
                backendPolicy.markAttempt(backend)
                val llm = try {
                    create(backend)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    engineBroken = true
                    Log.w(TAG, "모델을 올리지 못함: ${e.message}")
                    throw e
                }
                backendPolicy.markSuccess(backend)
                engine = llm
                Log.i(TAG, "모델 로딩 ${System.currentTimeMillis() - startedAt}ms ($backend)")
                llm
            }
        }
    }

    private fun create(backend: LlmInference.Backend): LlmInference {
        val cpuCache = if (backend == LlmInference.Backend.CPU) {
            val model = modelManager.modelFile
            CpuModelCache(context.cacheDir, model.name, listOf(
                BuildConfig.MEDIAPIPE_VERSION, Build.FINGERPRINT, Build.SUPPORTED_ABIS.joinToString(),
                model.absolutePath, model.length(), model.lastModified(), MAX_TOKENS, 1,
            ).joinToString("|"))
        } else null
        cpuCache?.let {
            Log.i(TAG, if (it.prepare()) "완료된 CPU 캐시 재사용" else "CPU 캐시 새로 준비")
        }
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelManager.modelFile.absolutePath)
            .setMaxTokens(MAX_TOKENS)
            // 뽑아내기 작업이라 창의성은 필요 없다. 항상 같은 답이 나오는 쪽이 낫고 더 빠르다
            .setMaxTopK(1)
            .setPreferredBackend(backend)
            .build()
        val created = LlmInference.createFromOptions(context, options)
        // SIGABRT는 catch로 막을 수 없으므로, 준비 중 죽은 캐시는 다음 실행 전에 걸러야 한다.
        runCatching { cpuCache?.markReady() }
            .onFailure { Log.w(TAG, "CPU 캐시 완료 표시 실패. 다음 실행에서 새로 준비합니다", it) }
        return created
    }

    fun close() {
        // 실행 중인 네이티브 세션의 엔진을 다른 스레드에서 없애지 않는다.
        if(!lock.tryLock())return
        try { if(!engineBroken) { runCatching { engine?.close() }; engine=null } }
        finally { lock.unlock() }
    }

    private companion object {
        const val TAG = "OnDeviceEventExtractor"

        /**
         * 프롬프트와 답을 합쳐 이 토큰 수를 넘으면 MediaPipe 가 실패한다.
         * 지시·예시(약 300) + 원문(최대 [LlmPrompt.MAX_SOURCE_CHARS] 글자, 한국어라 넉넉히 900) + 답(약 150).
         * 늘리면 KV 캐시 메모리도 같이 늘어서 여유만 두고 멈춘다.
         */
        const val MAX_TOKENS = 2048

        /**
         * 에뮬레이터 CPU 에서 한 건에 15~20초가 걸린다. 실기기는 더 빠르지만
         * 저사양 기기를 생각해 넉넉히 두고, 넘으면 정규식 결과로 넘어간다.
         */
        const val GENERATION_TIMEOUT_MS = 45_000L
    }
}
