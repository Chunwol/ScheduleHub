package com.moa.schedulehub.feature.capture

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.llm.EventExtractor
import com.moa.schedulehub.core.llm.ExtractionMerger
import com.moa.schedulehub.core.llm.OcrFieldCorrector
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventRules
import com.moa.schedulehub.core.model.EventValidation
import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.ocr.LinkFinder
import com.moa.schedulehub.core.ocr.TextRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 사진/텍스트 -> 인식 -> 추출 -> 확인·수정 -> 저장.
 *
 * 자동으로 채운 값은 초안일 뿐이라 화면에서 사용자가 고칠 수 있어야 하고,
 * 저장 버튼을 눌러야만 실제로 저장된다.
 *
 * **추출은 두 단계로 나눈다.** 모델이 답하는 데 몇 초 걸리는데 그동안 빈 화면을 보여 주면
 * 답답하다. 그래서 [quickExtractor] 로 즉시 채워 보여 주고, [smartExtractor] 결과가
 * 나중에 도착하면 [ExtractionMerger] 로 걸러 **사용자가 아직 손대지 않은 칸만** 조용히 바꿔 준다.
 * 기다리는 동안에도 화면은 그대로 쓸 수 있고, 그냥 저장해도 된다.
 */
class ConfirmViewModel(
    private val repository: EventRepository,
    private val imageStore: ImageStore,
    private val recognizer: TextRecognizer,
    private val linkFinder: LinkFinder,
    private val quickExtractor: EventExtractor,
    private val smartExtractor: EventExtractor,
    /** 오늘 날짜. 테스트에서 고정할 수 있게 밖에서 받는다 */
    private val clock: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    data class UiState(
        val step: Step = Step.IDLE,
        val imageUri: Uri? = null,
        /** OCR 원문 또는 붙여넣은 텍스트 */
        val sourceText: String = "",
        val draft: ExtractedEvent = ExtractedEvent(),
        /** 사용자가 화면에서 고친 값 */
        val title: String = "",
        val startAt: LocalDateTime? = null,
        val endAt: LocalDateTime? = null,
        val timeSpecified: Boolean = false,
        val endTimeSpecified: Boolean = false,
        val place: String = "",
        val memo: String = "",
        val category: Category = Category.ETC,
        /** 포스터의 QR 이나 글자에서 찾은 신청 링크 */
        val link: String? = null,
        /** 일정이 속한 활동. null 이면 활동 없이 일정만 등록한다 */
        val activityId: Long? = null,
        /** 뒤에서 모델이 다듬는 중. 화면은 이미 쓸 수 있는 상태다 */
        val refining: Boolean = false,
        /** 0 이 아니면 이미 저장된 일정을 고치는 중 */
        val editingId: Long = 0L,
        /** 같은 포스터를 이미 저장한 것 같을 때. 화면이 한 번 묻고 저장 여부를 정한다 */
        val duplicateOf: ScheduleEvent? = null,
        val errorMessage: String? = null,
        val savedId: Long? = null,
        /** 이미 지난 날짜인지. 막지는 않고 화면에서 알려 주기만 한다 */
        val isPast: Boolean = false,
    ) {
        enum class Step { IDLE, RECOGNIZING, EXTRACTING, READY, SAVING, SAVED }

        /** 화면을 아직 못 쓰는 상태. 뒤에서 다듬는 중인 건 여기 포함하지 않는다 */
        val isBusy: Boolean
            get() = step == Step.RECOGNIZING || step == Step.EXTRACTING || step == Step.SAVING

        /** 날짜를 못 뽑았으면 화면에서 눈에 띄게 표시한다 */
        val needsDateInput: Boolean get() = startAt == null
        val canSave: Boolean get() = title.isNotBlank() && startAt != null && !isBusy
        val isEditing: Boolean get() = editingId != 0L
    }

    /** 사용자가 직접 고친 칸. 자동 추출 결과가 늦게 와도 여기는 덮지 않는다 */
    private enum class Field { TITLE, START, END, PLACE, CATEGORY, MEMO }

    private val edited = mutableSetOf<Field>()

    /**
     * 고치는 중인 원본. 저장할 때 화면에 없는 값(처음 담은 시각 등)을 그대로 지키려고 들고 있는다.
     * 화면 상태에 넣지 않는 이유는, 화면이 다시 그려질 때마다 비교 대상이 되면 쓸데없이 갱신되기 때문이다.
     */
    private var editingOriginal: ScheduleEvent? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /** 사진에서 시작 */
    fun startFromImage(uri: Uri) {
        _uiState.update { it.copy(imageUri = uri, step = UiState.Step.RECOGNIZING, errorMessage = null) }
        viewModelScope.launch {
            val recognized = recognizer.recognize(uri).getOrElse { e ->
                _uiState.update {
                    it.copy(step = UiState.Step.READY, errorMessage = "글자를 읽지 못했습니다: ${e.message}")
                }
                return@launch
            }
            // 포스터의 QR 은 대개 신청 링크다. 글자와 따로 읽어 둔다
            val link = linkFinder.find(uri, recognized.text)
            _uiState.update { it.copy(sourceText = recognized.text, link = link) }
            runExtraction(recognized)
        }
    }

    /** 붙여넣은 텍스트에서 시작 (문자 인식 단계를 건너뛴다) */
    fun startFromText(text: String) {
        _uiState.update {
            it.copy(sourceText = text, link = linkFinder.findInText(text), errorMessage = null)
        }
        viewModelScope.launch { runExtraction(RecognizedText.ofPlainText(text)) }
    }

    /**
     * 이미 저장된 일정을 고친다. 인식은 다시 하지 않는다.
     * 원문과 사진은 그대로 두고 사용자가 고친 값만 덮어쓴다.
     */
    fun startEditing(eventId: Long) {
        _uiState.update { it.copy(step = UiState.Step.RECOGNIZING) }
        viewModelScope.launch {
            val event = repository.find(eventId)
            if (event == null) {
                _uiState.update {
                    it.copy(step = UiState.Step.READY, errorMessage = "일정을 찾지 못했습니다.")
                }
                return@launch
            }
            editingOriginal = event
            _uiState.update {
                it.copy(
                    step = UiState.Step.READY,
                    editingId = event.id,
                    imageUri = event.imageUri?.let(Uri::parse),
                    sourceText = event.sourceText.orEmpty(),
                    link = event.link,
                    activityId = event.activityId,
                    title = event.title,
                    startAt = event.startAt,
                    endAt = event.endAt,
                    timeSpecified = event.timeSpecified,
                    endTimeSpecified = event.endTimeSpecified,
                    place = event.place.orEmpty(),
                    memo = event.memo.orEmpty(),
                    category = event.category,
                    isPast = isPast(event.startAt),
                )
            }
        }
    }

    private suspend fun runExtraction(recognized: RecognizedText) {
        _uiState.update { it.copy(step = UiState.Step.EXTRACTING) }
        val today = clock()

        // 1단계: 바로 나오는 결과로 화면부터 띄운다
        val quick = quickExtractor.extract(recognized, today).getOrNull()
            ?: ExtractedEvent(source = ExtractedEvent.Source.REGEX)
        val display = OcrFieldCorrector(recognized).event(quick)
        _uiState.update { it.fill(display).copy(step = UiState.Step.READY, refining = true) }

        // 2단계: 모델 결과가 오면 손대지 않은 칸만 바꾼다
        refine(recognized, quick, today)
    }

    private suspend fun refine(recognized: RecognizedText, quick: ExtractedEvent, today: LocalDate) {
        val smart = smartExtractor.extract(recognized, today).getOrNull()
        if (smart == null || smart.isEmpty) {
            // 모델이 없거나 실패했다. 1단계 결과를 그대로 쓴다
            _uiState.update { it.copy(refining = false) }
            return
        }
        // 모델이 원문에 없는 값을 지어냈을 수 있어 칸별로 따져 합친다
        val better = OcrFieldCorrector(recognized).event(ExtractionMerger.merge(quick, smart, recognized, today))
        _uiState.update { it.fill(better).copy(refining = false) }
    }

    /**
     * 자동으로 뽑은 값을 칸에 넣는다.
     *
     * **사용자가 이미 고친 칸은 건드리지 않는다.** 1단계 결과도 마찬가지다.
     * 인식이 끝나기 전에 제목을 타이핑하기 시작하는 사람이 있는데,
     * 그때 자동 값이 들어오면 쓰던 글자가 날아간다.
     */
    private fun UiState.fill(draft: ExtractedEvent): UiState = copy(
        draft = draft,
        title = if (Field.TITLE in edited) title else draft.title ?: title,
        startAt = if (Field.START in edited) startAt else draft.startAt ?: startAt,
        endAt = if (Field.END in edited) endAt else draft.endAt ?: endAt,
        timeSpecified = if (Field.START in edited) timeSpecified
            else draft.timeSpecified ?: draft.startAt?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT }
                ?: timeSpecified,
        endTimeSpecified = if (Field.END in edited || draft.endAt == null) endTimeSpecified
            else draft.endAt?.toLocalTime()?.let { it != java.time.LocalTime.MIDNIGHT && it != java.time.LocalTime.of(23, 59) } ?: false,
        place = if (Field.PLACE in edited) place else draft.place ?: place,
        category = if (Field.CATEGORY in edited) category else draft.category,
        // 모델이 요약해 주면 메모 칸 초안으로 넣는다
        memo = if (Field.MEMO in edited) memo else draft.summary ?: memo,
        isPast = isPast(if (Field.START in edited) startAt else draft.startAt ?: startAt),
    )

    private fun isPast(at: LocalDateTime?): Boolean =
        at?.toLocalDate()?.isBefore(clock()) == true

    /**
     * 화면이 값을 되돌려 줄 때도 이 함수가 불린다. 그래서 지금 값과 같으면 사용자가 고친 게 아니다.
     * 이렇게 걸러야 자동으로 채운 값을 사용자가 고친 것으로 오해하지 않는다.
     */
    private fun <T> change(field: Field, current: T, incoming: T, apply: () -> Unit) {
        if (current == incoming) return
        edited += field
        apply()
    }

    fun onTitleChanged(v: String) = change(Field.TITLE, _uiState.value.title, v) {
        _uiState.update { it.copy(title = v) }
    }

    fun onPlaceChanged(v: String) = change(Field.PLACE, _uiState.value.place, v) {
        _uiState.update { it.copy(place = v) }
    }

    fun onCategoryChanged(v: Category) = change(Field.CATEGORY, _uiState.value.category, v) {
        _uiState.update { it.copy(category = v) }
    }

    // 날짜·시각 선택기의 확인 콜백만 연결한다. 같은 00:00을 골라도 명시한 시각이다.
    fun onStartChanged(v: LocalDateTime?, timeSpecified: Boolean = v != null) {
        edited += Field.START
        _uiState.update { it.copy(startAt = v, timeSpecified = v != null && timeSpecified, isPast = isPast(v)) }
    }

    fun onEndChanged(v: LocalDateTime?, timeSpecified: Boolean = v != null) {
        edited += Field.END
        _uiState.update { it.copy(endAt = v, endTimeSpecified = v != null && timeSpecified) }
    }

    fun onMemoChanged(v: String) = change(Field.MEMO, _uiState.value.memo, v) {
        _uiState.update { it.copy(memo = v) }
    }

    fun onLinkChanged(v: String) = _uiState.update { it.copy(link = v.trim().ifBlank { null }) }

    /**
     * 일정을 다른 활동으로 옮기거나(id), 활동에서 빼서 일정만 남긴다(null).
     * 원본 자료는 저장할 때 저장소가 같은 활동으로 맞춘다.
     */
    fun onActivityChanged(id: Long?) = _uiState.update { it.copy(activityId = id) }

    fun consumeError() = _uiState.update { it.copy(errorMessage = null) }

    /** 중복 확인 창을 닫았을 때 */
    fun consumeDuplicate() = _uiState.update { it.copy(duplicateOf = null) }

    /**
     * @param allowDuplicate 중복이라고 알린 뒤 사용자가 그래도 저장하겠다고 한 경우 true
     */
    fun save(allowDuplicate: Boolean = false) {
        val s = _uiState.value
        // 저장 중에 한 번 더 누른 경우. 같은 일정이 두 번 들어가면 안 된다
        if (s.step == UiState.Step.SAVING || s.step == UiState.Step.SAVED) return

        // 검사를 먼저 한다. 버튼이 비활성이라 못 누를 뿐 다른 곳에서도 부를 수 있고,
        // 아무 일도 안 일어나면 사용자는 왜 저장이 안 되는지 알 길이 없다
        val validation = EventRules.validate(s.toEvent())
        if (validation is EventValidation.Invalid) {
            _uiState.update { it.copy(errorMessage = validation.message) }
            return
        }
        if (s.isBusy) return

        _uiState.update { it.copy(step = UiState.Step.SAVING, duplicateOf = null) }
        viewModelScope.launch {
            val event = s.toEvent()

            if (!allowDuplicate) {
                val duplicate = runCatching { EventRules.findDuplicate(event, repository.all()) }
                    .getOrNull()
                if (duplicate != null) {
                    _uiState.update {
                        it.copy(step = UiState.Step.READY, duplicateOf = duplicate)
                    }
                    return@launch
                }
            }

            runCatching {
                // 갤러리 Uri 는 이 화면에서만 통하는 임시 권한이라 지금 복사해 둔다.
                // 복사할 게 없으면(고치는 중이라 이미 앱 저장소에 있는 사진) 원래 경로를 그대로 지킨다.
                // 여기서 null 로 덮으면 고치기 한 번에 포스터 사진이 사라진다
                val kept = s.imageUri?.let { imageStore.persist(it) }?.toString()
                    ?: editingOriginal?.imageUri
                repository.save(event.copy(imageUri = kept))
            }.onSuccess { id ->
                _uiState.update { it.copy(step = UiState.Step.SAVED, savedId = id) }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(step = UiState.Step.READY, errorMessage = "저장에 실패했습니다: ${e.message}")
                }
            }
        }
    }

    private fun UiState.toEvent(): ScheduleEvent {
        val original = editingOriginal
        return ScheduleEvent(
            id = editingId,
            title = title.trim(),
            startAt = startAt,
            endAt = endAt,
            timeSpecified = timeSpecified,
            endTimeSpecified = endTimeSpecified,
            activityId = activityId,
            sourceId = original?.sourceId,
            // 표시용 값이다. 활동을 바꿨으면 저장한 뒤 저장소가 새 활동의 값으로 채운다
            activityTitle = original?.activityTitle?.takeIf { original.activityId == activityId },
            activityColor = original?.activityColor?.takeIf { original.activityId == activityId },
            activityStatus = original?.activityStatus?.takeIf { original.activityId == activityId },
            place = place.trim().ifBlank { null },
            memo = memo.trim().ifBlank { null },
            category = category,
            completedAt = original?.completedAt,
            // 고칠 때 사용자가 정해 둔 알림이 기본값으로 되돌아가지 않게 한다
            reminders = original?.reminders ?: ScheduleEvent.DEFAULT_REMINDERS,
            link = link,
            imageUri = imageUri?.toString(),
            sourceText = sourceText.ifBlank { null },
            // 고치는 중이면 처음 담은 시각을 지킨다. 여기서 now() 를 쓰면 고칠 때마다 목록 맨 위로 올라온다
            createdAt = original?.createdAt ?: LocalDateTime.now(),
        )
    }

    class Factory(private val entryPoint: CaptureEntryPoint) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ConfirmViewModel(
            repository = entryPoint.eventRepository,
            imageStore = entryPoint.imageStore,
            recognizer = entryPoint.textRecognizer,
            linkFinder = entryPoint.linkFinder,
            quickExtractor = entryPoint.quickExtractor,
            smartExtractor = entryPoint.smartExtractor,
        ) as T
    }
}
