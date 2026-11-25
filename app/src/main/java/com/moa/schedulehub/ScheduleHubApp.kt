package com.moa.schedulehub

import android.app.Application
import android.util.Log
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.data.createEventRepository
import com.moa.schedulehub.core.data.createImageStore
import com.moa.schedulehub.core.data.createWorkspaceRepository
import com.moa.schedulehub.core.llm.EventExtractor
import com.moa.schedulehub.core.llm.ActivityEventExtractor
import com.moa.schedulehub.core.llm.LlmModel
import com.moa.schedulehub.core.llm.LlmModelManager
import com.moa.schedulehub.core.llm.OnDeviceEventExtractor
import com.moa.schedulehub.core.llm.OpenRouterEventExtractor
import com.moa.schedulehub.core.llm.RegexEventExtractor
import com.moa.schedulehub.core.ocr.LinkFinder
import com.moa.schedulehub.core.ocr.createLinkFinder
import com.moa.schedulehub.core.ocr.MlKitTextRecognizer
import com.moa.schedulehub.core.ocr.CombinedTextRecognizer
import com.moa.schedulehub.core.ocr.PaddleTextRecognizer
import com.moa.schedulehub.core.ocr.PixelLayoutTextRecognizer
import com.moa.schedulehub.core.ocr.TitleVerifiedTextRecognizer
import com.moa.schedulehub.core.llm.ActivityExtractor
import com.moa.schedulehub.core.llm.OcrEvidenceFusion
import com.moa.schedulehub.core.ocr.TextRecognizer
import com.moa.schedulehub.core.reminder.ReminderScheduler
import com.moa.schedulehub.core.reminder.createReminderScheduler
import com.moa.schedulehub.widget.EventWidgetProvider
import com.moa.schedulehub.feature.capture.CaptureEntryPoint
import com.moa.schedulehub.feature.schedule.ScheduleEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class ScheduleHubApp : Application(), CaptureEntryPoint, ScheduleEntryPoint {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val eventRepository: EventRepository by lazy { createEventRepository(this) }

    override val imageStore: ImageStore by lazy { createImageStore(this) }

    override val textRecognizer: TextRecognizer by lazy {
        val korean=PaddleTextRecognizer(this,numericCheck=true,readRuledTables=true)
        val combined=PixelLayoutTextRecognizer(this,CombinedTextRecognizer(MlKitTextRecognizer(this),korean) { first,second ->
            OcrEvidenceFusion.combine(first,second)
        })
        TitleVerifiedTextRecognizer(combined,korean) { source ->
            ActivityExtractor.quick(source).let { draft -> listOf(draft.title)+draft.events.mapNotNull { it.title } }
        }
    }

    override val linkFinder: LinkFinder by lazy { createLinkFinder(this) }

    override val modelManager: LlmModelManager by lazy { LlmModelManager(this) }

    override val quickExtractor: EventExtractor by lazy { RegexEventExtractor() }

    private val onDevice: ActivityEventExtractor by lazy {
        OnDeviceEventExtractor(this, modelManager)
    }

    val aiSettings: AiSettings by lazy { AiSettings(this) }

    private val cloud: ActivityEventExtractor by lazy {
        OpenRouterEventExtractor(apiKey = { aiSettings.apiKey }, model = { aiSettings.model })
    }

    override val smartExtractor: EventExtractor get() = if (aiSettings.useCloud) cloud else onDevice

    private val reminders: ReminderScheduler by lazy { createReminderScheduler(this) }

    override fun onCreate() {
        super.onCreate()
        verifyModelAtStartup()
        watchEvents()
    }

    private fun verifyModelAtStartup() {
        appScope.launch {
            modelManager.verifyOrInstallAtStartup()
                .onFailure { Log.w(TAG, "모델 확인 못 함 (규칙 기반 인식으로 동작): ${it.message}") }
        }
    }

    private fun watchEvents() {
        appScope.launch {
            createWorkspaceRepository(this@ScheduleHubApp).observe()
                .distinctUntilChanged()
                .catch { Log.w(TAG, "일정 목록을 지켜보지 못함: ${it.message}") }
                .collect { workspace ->
                    reminders.sync(workspace.events)
                    runCatching { EventWidgetProvider.refresh(this@ScheduleHubApp) }
                    runCatching { imageStore.cleanupOrphans(
                        (workspace.events.mapNotNull { it.imageUri } + workspace.sources.mapNotNull { it.imageUri }).toSet()
                    ) }
                }
        }
    }

    private suspend fun cleanupPosters(events: List<com.moa.schedulehub.core.model.ScheduleEvent>) {
        runCatching { imageStore.cleanupOrphans(events.mapNotNull { it.imageUri }.toSet()) }
            .onSuccess { if (it > 0) Log.i(TAG, "남은 포스터 사진 ${it}장 정리") }
            .onFailure { Log.w(TAG, "포스터 정리 실패: ${it.message}") }
    }

    override fun warmUpModel() {
        appScope.launch {
            if (!modelManager.isReady()) return@launch
            runCatching { onDevice.warmUp() }
                .onFailure { Log.w(TAG, "모델 예열 실패 (그대로 진행): ${it.message}") }
        }
    }

    private companion object {
        const val TAG = "ScheduleHubApp"
    }
}
