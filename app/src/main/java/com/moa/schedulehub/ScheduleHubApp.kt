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

/**
 * 의존성을 여기서 한 번 조립한다. DI 라이브러리는 아직 안 쓴다.
 *
 * 항목 분리는 **기기 안에서만** 처리한다. 외부 AI API 는 쓰지 않는다.
 * 모델 파일이 아직 없으면 [OnDeviceEventExtractor] 가 실패를 돌려주고
 * 확인 화면이 정규식 결과를 그대로 쓰므로 앱은 그대로 동작한다.
 */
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

    /** 설정에서 클라우드를 켰으면 OpenRouter, 아니면 기기 안 모델 */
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

    /**
     * APK 에 들어 있는 모델을 앱 저장소로 옮긴다. 이미 옮겼으면 크기만 확인하고 끝난다.
     *
     * MediaPipe 가 파일 경로만 받아서 한 번은 복사해야 한다. 첫 화면을 막지 않게 뒤에서 하고,
     * 끝나기 전에 포스터를 넣으면 규칙 기반 인식 결과만 나온다.
     */
    private fun verifyModelAtStartup() {
        appScope.launch {
            modelManager.verifyOrInstallAtStartup()
                .onFailure { Log.w(TAG, "모델 확인 못 함 (규칙 기반 인식으로 동작): ${it.message}") }
        }
    }

    /**
     * 저장된 일정이 바뀔 때마다 알림 예약과 보관 파일을 맞춘다.
     *
     * 저장·수정·삭제하는 화면마다 알림을 챙기게 하면 한 곳만 빠져도 유령 알림이 남는다.
     * 저장소 한 곳을 지켜보는 쪽이 빠뜨릴 수가 없다.
     */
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

    /**
     * 어느 일정도 참조하지 않는 포스터 사진을 지운다.
     *
     * 사진을 복사한 뒤 저장이 실패했거나, 지우는 도중 앱이 죽으면 파일만 남는다.
     * 사용자 눈에 안 보이면서 저장 공간만 먹으므로 목록이 바뀔 때 같이 치운다.
     * **일정 목록을 제대로 읽었을 때만** 부른다. 못 읽어서 빈 목록이 온 것과 구분이 안 되면
     * 멀쩡한 사진을 지우게 된다. 여기서는 Room 이 실제로 준 목록이라 그 걱정이 없다.
     */
    private suspend fun cleanupPosters(events: List<com.moa.schedulehub.core.model.ScheduleEvent>) {
        runCatching { imageStore.cleanupOrphans(events.mapNotNull { it.imageUri }.toSet()) }
            .onSuccess { if (it > 0) Log.i(TAG, "남은 포스터 사진 ${it}장 정리") }
            .onFailure { Log.w(TAG, "포스터 정리 실패: ${it.message}") }
    }

    /**
     * 모델을 미리 올려 둔다.
     *
     * 첫 호출 때 로딩에 몇 초가 걸리는데, 사용자가 사진을 고르는 동안 끝내 두면
     * 확인 화면에서 그만큼 덜 기다린다. 실패해도 그냥 넘어간다.
     */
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
