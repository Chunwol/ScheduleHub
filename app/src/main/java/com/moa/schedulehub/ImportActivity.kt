package com.moa.schedulehub

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.databinding.ActivityImportBinding
import com.moa.schedulehub.databinding.ItemImportEventBinding
import com.moa.schedulehub.feature.schedule.home.DocumentScannerFactory
import com.moa.schedulehub.feature.schedule.home.ScannerModuleInstaller
import com.moa.schedulehub.feature.schedule.workspace.Destination
import com.moa.schedulehub.feature.schedule.workspace.ImportRow
import com.moa.schedulehub.feature.schedule.workspace.ImportState
import com.moa.schedulehub.feature.schedule.workspace.ImportViewModel
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * 일정 등록 화면. 한 화면 안에서 네 단계를 바꿔 보여 준다.
 * 등록 방식 선택 → (텍스트 입력) → 분석 중 → 인식 결과 확인·저장
 */
class ImportActivity : AppCompatActivity() {

    // 입력칸 바깥을 누르면 키보드를 내린다
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        hideKeyboardOnOutsideTouch(ev)
        return super.dispatchTouchEvent(ev)
    }
    private enum class Method { CAMERA, ALBUM, TEXT, MANUAL }

    private lateinit var binding: ActivityImportBinding
    private val viewModel by viewModels<ImportViewModel>()

    private var method: Method? = null
    private var showText = false
    private var pendingAnalyze = false
    private var existingActivities: List<ActivityFolder> = emptyList()
    private var shownRows: List<ImportRow>? = null
    private var building = false
    private var lastError: String? = null
    private var finished = false
    private var reopensActivity = false

    // 방식 시트에서 바로 들어왔으면 뒤로가기는 방식 선택 화면이 아니라 이전 화면으로 간다
    private val startedFromSheet by lazy { intent.getStringExtra("importMethod") != null }

    // 결과 화면에서 직접 붙인 자료(사진·파일). 저장할 때 활동 자료로 함께 보관한다
    private class Pending(val uri: Uri, val isImage: Boolean, val name: String)
    private val pending = mutableListOf<Pending>()
    private val materialPhotoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) addPending(Pending(uri, true, displayName(uri) ?: "사진 ${pending.size + 1}"))
    }
    private val materialFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addPending(Pending(uri, false, displayName(uri) ?: "파일 ${pending.size + 1}"))
    }

    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) startImage(uri) else if (startedFromSheet) finish()
    }
    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val uri = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.firstOrNull()?.imageUri
        if (uri != null) startImage(uri) else if (startedFromSheet) finish()
    }

    private val targetActivityId by lazy {
        intent.getLongExtra("activityId", 0L)
    }
    private var targetApplied = false
    // 단일 일정(활동 없이, 또는 활동 안에 하나)을 넣는 모드에서는 일정 카드를 하나만 둔다
    private val singleMode get() = standaloneMode || targetActivityId != 0L
    // 단일 일정 추가로 들어왔으면 활동 없이 일정만 저장한다
    private val standaloneMode by lazy { intent.getBooleanExtra("standalone", false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityImportBinding.inflate(layoutInflater)
        setContentView(binding.root)
        savedInstanceState?.let(viewModel::restore)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // 키보드가 올라오면 그 높이만큼 아래 여백을 늘려 입력칸과 등록 버튼이 가려지지 않게 한다
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            insets
        }

        binding.btnBack.setOnClickListener { goBack() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })

        setupMethodCards()
        setupDestination()
        setupReviewFields()

        val selectedMethod = intent.getStringExtra("importMethod")

        method = Method.entries.firstOrNull {
            it.name == selectedMethod
        }

        if (method != null) {
            confirmMethod()
        }

        binding.btnPrimary.setOnClickListener { onPrimary() }
        // AI 안내 문구는 한 줄로 접어 두고, 누르면 전체를 펼친다
        binding.textNotice.maxLines = 1
        binding.textNotice.ellipsize = android.text.TextUtils.TruncateAt.END
        showNoticeArrow()
        binding.textNotice.setOnClickListener {
            val open = binding.textNotice.maxLines == 1
            binding.textNotice.maxLines = if (open) Int.MAX_VALUE else 1
            showNoticeArrow()
        }
        if (singleMode) applySingleLayout()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.state.collect(::render) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        viewModel.saveState(outState)
    }

    // ---------- 등록 방식 ----------
    private fun setupMethodCards() {
        val cards = mapOf(
            binding.cardCamera to Method.CAMERA,
            binding.cardAlbum to Method.ALBUM,
            binding.cardText to Method.TEXT,
            binding.cardManual to Method.MANUAL,
        )
        cards.forEach { (card, value) ->
            card.setOnClickListener {
                method = value
                cards.keys.forEach { it.isSelected = it == card }
            }
        }
    }

    private fun setupDestination() {
        binding.groupDest.setOnCheckedChangeListener { _, checkedId ->
            binding.spinnerExisting.visibility = if (checkedId == R.id.radioExisting) View.VISIBLE else View.GONE
            applyDestination()
        }
        binding.spinnerExisting.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = applyDestination()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun applyDestination() {
        when (binding.groupDest.checkedRadioButtonId) {
            R.id.radioExisting -> viewModel.destination(
                Destination.EXISTING,
                existingActivities.getOrNull(binding.spinnerExisting.selectedItemPosition)?.id,
            )
            R.id.radioStandalone -> viewModel.destination(Destination.STANDALONE)
            else -> viewModel.destination(Destination.NEW)
        }
    }

    private fun onPrimary() {
        val state = viewModel.state.value
        when {
            state.stage == 1 -> save(state)
            showText -> {
                // 앞서 고른 사진·파일이 남아 있으면 지우고 글만으로 분석한다
                viewModel.clearImage()
                viewModel.input(binding.editText.text.toString())
                viewModel.analyze()
            }
            else -> confirmMethod()
        }
    }

    private fun confirmMethod() {
        when (method) {
            null -> toast("등록 방식을 선택하세요.")
            Method.CAMERA -> startScan()
            Method.ALBUM -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            Method.TEXT -> {
                showText = true
                render(viewModel.state.value)
            }
            Method.MANUAL -> {
                viewModel.manual()
                applyDestination() // manual()이 저장 방식을 바꾸므로 사용자가 고른 값으로 되돌린다
                viewModel.add(ScheduleEvent(title = ""))
            }
        }
    }

    private fun startImage(uri: Uri) {
        viewModel.setImage(uri)
        viewModel.analyze()
    }

    private fun startScan() {
        val scanner = DocumentScannerFactory.create()
        ScannerModuleInstaller.ensureInstalled(this, scanner)
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { toast("문서 스캐너를 열 수 없어요."); if (startedFromSheet) finish() }
    }

    // 접힌 안내 문구는 ▾, 펼친 문구는 ▴ 를 끝에 붙여 눌러서 펼칠 수 있음을 알려 준다
    private fun showNoticeArrow() {
        val open = binding.textNotice.maxLines != 1
        binding.textNotice.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0, 0, if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more, 0
        )
    }

    private fun goBack() {
        val state = viewModel.state.value
        // 인식 결과를 확인하는 중에 나가면 인식한 내용이 사라지므로 한 번 묻는다
        if (state.stage == 1 && !state.working) {
            AlertDialog.Builder(this)
                .setTitle("나갈까요?")
                .setMessage("인식한 내용이 저장되지 않고 사라져요.")
                .setNegativeButton("계속 확인", null)
                .setPositiveButton("나가기") { _, _ -> leave(state) }
                .create()
                .showRounded()
            return
        }
        leave(state)
    }

    private fun leave(state: ImportState) {
        when {
            startedFromSheet && !showText -> finish()
            state.working || state.stage == 1 -> viewModel.back()
            showText -> {
                showText = false
                render(state)
            }
            else -> finish()
        }
    }

    // ---------- 인식 결과 ----------
    private fun setupReviewFields() {
        binding.spinnerCategory.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, Category.entries.map { it.label }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerCategory.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!building) viewModel.activityCategory(Category.entries[position])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        binding.editTitle.doAfterTextChanged {
            if (building) return@doAfterTextChanged
            val text = it?.toString().orEmpty()
            if (viewModel.state.value.destination == Destination.NEW) viewModel.activityName(text) else viewModel.sourceTitle(text)
        }
        binding.btnPickPhoto.setOnClickListener {
            materialPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        binding.btnPickFile.setOnClickListener { materialFilePicker.launch(MATERIAL_FILE_TYPES) }
        binding.btnAddEvent.setOnClickListener { viewModel.add(ScheduleEvent(title = "")) }
        binding.btnStopRefining.setOnClickListener { viewModel.stopRefining() }
        binding.btnShowRaw.setOnClickListener {
            val raw = viewModel.state.value.raw.ifBlank { "읽어낸 원문이 없습니다." }
            AlertDialog.Builder(this).setTitle("인식한 원문").setMessage(raw).setPositiveButton("확인", null).create().showRounded()
        }
    }

    private fun render(state: ImportState) {
        // 파일 복사가 끝나면 이어서 분석한다
        if (pendingAnalyze && state.error != null) pendingAnalyze = false
        if (pendingAnalyze && state.document != null && !state.working) {
            pendingAnalyze = false
            viewModel.analyze()
        }

        existingActivities = state.workspace.activities
        updateExistingSpinner()

        if (!targetApplied && targetActivityId != 0L) {
            val index = existingActivities.indexOfFirst {
                it.id == targetActivityId
            }

            if (index >= 0) {
                targetApplied = true

                binding.radioExisting.isChecked = true
                binding.spinnerExisting.setSelection(index)

                viewModel.destination(
                    Destination.EXISTING,
                    targetActivityId
                )
            }
        }

        if (!targetApplied && standaloneMode) {
            targetApplied = true
            binding.radioStandalone.isChecked = true
            viewModel.destination(Destination.STANDALONE)
        }

        val review = !state.working && state.stage == 1
        binding.panelLoading.visibility = if (state.working) View.VISIBLE else View.GONE
        binding.panelReview.visibility = if (review) View.VISIBLE else View.GONE
        binding.panelText.visibility = if (!state.working && !review && showText) View.VISIBLE else View.GONE
        // 시트에서 바로 들어왔으면 등록 방식 고르는 화면은 보여 주지 않는다
        binding.panelMethod.visibility = if (!state.working && !review && !showText && !startedFromSheet) View.VISIBLE else View.GONE
        binding.btnPrimary.visibility = if (state.working) View.GONE else View.VISIBLE
        binding.textProgress.text = state.progress.orEmpty()

        when {
            review -> {
                binding.textHeader.text = if (state.destination == Destination.NEW && targetActivityId == 0L) "활동 추가" else "단일 일정 추가"
                // 활동이 정해지지 않은 단독 일정에는 붙일 곳이 없어 자료 칸을 숨긴다
                // 단일 일정이면 활동 이름·자료 칸 없이 일정 내용(제목, 날짜, 분류, 장소, 링크, 메모)만 보여 준다
                binding.sectionMaterial.visibility = if (state.destination == Destination.STANDALONE || singleMode) View.GONE else View.VISIBLE
                binding.labelTitle.visibility = if (singleMode) View.GONE else View.VISIBLE
                binding.editTitle.visibility = if (singleMode) View.GONE else View.VISIBLE
                // 인식한 제목을 일정 제목 칸에 한 번 채워 준다
                val first = state.rows.firstOrNull()
                if (singleMode && first != null && first.event.title.isBlank() && state.title.isNotBlank()) {
                    viewModel.revise(0, first.event.copy(title = state.title))
                }
                binding.btnPrimary.text = if (state.destination == Destination.NEW) "활동 추가" else "일정 등록"
                bindReview(state)
            }
            showText -> {
                binding.textHeader.text = "텍스트 입력"
                binding.btnPrimary.text = "다음"
            }
            state.working -> binding.textHeader.text = "일정 인식"
            else -> {
                binding.textHeader.text = "일정 등록"
                binding.btnPrimary.text = "확인"
            }
        }

        if (state.error != null && state.error != lastError) toast(state.error!!)
        lastError = state.error
        if (state.saved && !finished) {
            finished = true
            toast(if (reopensActivity) "등록되었습니다. 활동은 진행 중으로 바꿨어요." else "등록되었습니다.")
            finish()
        }
    }

    private fun updateExistingSpinner() {
        val names = existingActivities.map { it.title }
        val adapter = binding.spinnerExisting.adapter as? ArrayAdapter<*>
        val current = (0 until (adapter?.count ?: 0)).map { adapter!!.getItem(it).toString() }
        if (current == names) return
        binding.spinnerExisting.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    /** 기존 활동에 일정을 넣는 중이면 그 활동. 새 활동이나 단독 일정이면 null */
    private fun targetFolder(state: ImportState): ActivityFolder? =
        if (state.destination == Destination.EXISTING) existingActivities.firstOrNull { it.id == state.activityId } else null

    private var prefillPlace = ""
    private var prefillMemo = ""

    private fun bindReview(state: ImportState) {
        building = true
        // 사진
        val source = state.sourceUri
        binding.imageSource.visibility = if (source != null) View.VISIBLE else View.GONE
        if (source != null) binding.imageSource.setImageURI(Uri.parse(source))

        // AI 상태 안내
        val notice = state.notice
        binding.textNotice.visibility = if (notice.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.textNotice.text = notice
        binding.btnStopRefining.visibility = if (state.refining) View.VISIBLE else View.GONE

        // 제목: 새 활동이면 활동 이름, 아니면 자료 이름
        val newActivity = state.destination == Destination.NEW
        binding.labelTitle.text = if (newActivity) "활동 이름" else "자료 이름"
        val title = if (newActivity) state.activityTitle else state.title
        if (!binding.editTitle.hasFocus() && binding.editTitle.text.toString() != title) binding.editTitle.setText(title)
        // 기존 활동에 넣는 일정은 그 활동의 카테고리를 따르므로 카테고리 칸을 고정한다
        val target = targetFolder(state)
        val shownCategory = target?.category ?: state.category
        binding.spinnerCategory.isEnabled = target == null
        if (binding.spinnerCategory.selectedItemPosition != shownCategory.ordinal) {
            binding.spinnerCategory.setSelection(shownCategory.ordinal)
        }
        if (binding.editLink.text.isBlank() && !state.link.isNullOrBlank()) binding.editLink.setText(state.link)
        // 인식한 장소·메모(AI 요약)를 아래 칸에 미리 채워 보여 준다 (사용자가 쓰는 중이면 건드리지 않는다)
        val rowEvents = state.rows.filter { it.selected }.map { it.event }
        if (!binding.editPlace.hasFocus() && binding.editPlace.text.toString() == prefillPlace) {
            prefillPlace = rowEvents.firstNotNullOfOrNull { it.place?.takeIf(String::isNotBlank) }.orEmpty()
            binding.editPlace.setText(prefillPlace)
        }
        if (!binding.editMemo.hasFocus() && binding.editMemo.text.toString() == prefillMemo) {
            prefillMemo = (state.summary.takeIf { it.isNotBlank() } ?: rowEvents.firstNotNullOfOrNull { it.memo?.takeIf(String::isNotBlank) }).orEmpty()
            binding.editMemo.setText(prefillMemo)
        }
        building = false

        // 일정 카드: 사용자가 입력 중일 때는 다시 그리지 않는다
        val single = singleMode
        binding.labelEvents.text = if (single) "일정" else "세부 일정"
        binding.hintEvents.visibility = if (single) View.GONE else View.VISIBLE
        // 사진에서 여러 개가 인식돼도 첫 일정만 남긴다
        if (single) state.rows.forEachIndexed { index, row -> if (index > 0 && row.selected) viewModel.select(index) }
        // 지난 날짜 등으로 꺼져 있어도 단일 일정은 첫 일정을 반드시 포함한다 (빼기 버튼이 없다)
        if (single && state.rows.firstOrNull()?.selected == false) viewModel.select(0)
        binding.btnAddEvent.visibility = if (single && state.rows.isNotEmpty()) View.GONE else View.VISIBLE
        if (state.rows != shownRows) {
            shownRows = state.rows
            building = true
            binding.rowsContainer.removeAllViews()
            val shown = if (single) state.rows.take(1) else state.rows
            shown.forEachIndexed { index, row -> binding.rowsContainer.addView(rowView(index, row)) }
            building = false
        }
    }

    private fun rowView(index: Int, row: ImportRow): View {
        val b = ItemImportEventBinding.inflate(LayoutInflater.from(this), binding.rowsContainer, false)
        val event = row.event
        // 사용자가 빼지 않았는데 꺼져 있는 일정은 인식이 불확실해 자동으로 뺀 것이므로 이유를 알려 준다
        val autoExcluded = !row.selected && !row.edited
        val label = if (singleMode) "일정" else "일정 ${index + 1}"
        b.textLabel.text = if (autoExcluded) {
            android.text.SpannableStringBuilder(label).apply {
                val start = length
                append("\n불확실해서 뺐어요. 맞으면 '다시 포함'을 누르세요.")
                val flag = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), start, length, flag)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), start, length, flag)
                setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.parseColor("#B26A00")), start, length, flag)
            }
        } else {
            label
        }
        if (singleMode) {
            // 카드 테두리와 "일정" 머리글 없이 입력 칸만 둔다
            b.rowHeader.visibility = View.GONE
            // 머리글을 없앤 대신 각 칸이 무엇인지 라벨을 붙인다
            b.labelEventTitle.visibility = View.VISIBLE
            b.labelStart.visibility = View.VISIBLE
            b.labelEnd.visibility = View.VISIBLE
            b.root.background = null
            b.root.setPadding(0, 0, 0, 0)
            (b.root.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = 0
        }
        b.btnRemove.text = if (row.selected) "삭제" else "다시 포함"
        b.root.alpha = if (row.selected) 1f else 0.45f
        b.editEventTitle.setText(event.title)
        b.editStartDate.setText(event.startAt?.format(DATE_FORMAT).orEmpty())
        b.editStartTime.setText(if (event.timeSpecified) event.startAt?.format(TIME_FORMAT).orEmpty() else "")
        b.editEndDate.setText(event.endAt?.format(DATE_FORMAT).orEmpty())
        b.editEndTime.setText(if (event.endTimeSpecified) event.endAt?.format(TIME_FORMAT).orEmpty() else "")

        b.btnRemove.setOnClickListener { viewModel.select(index) }
        b.editEventTitle.doAfterTextChanged {
            if (!building) update(index) { e -> e.copy(title = it?.toString().orEmpty()) }
        }
        b.editStartDate.setOnClickListener {
            pickDate(rowEvent(index).startAt?.toLocalDate()) { date ->
                update(index) { e -> e.copy(startAt = date.atTime(e.startAt?.toLocalTime() ?: LocalTime.MIDNIGHT)) }
                b.editStartDate.setText(date.format(DATE_FORMAT))
            }
        }
        b.editStartTime.setOnClickListener {
            val start = rowEvent(index).startAt ?: return@setOnClickListener toast("시작일을 먼저 선택하세요.")
            pickTime(if (rowEvent(index).timeSpecified) start.toLocalTime() else null) { time ->
                update(index) { e -> e.copy(startAt = start.toLocalDate().atTime(time), timeSpecified = true) }
                b.editStartTime.setText(time.format(TIME_FORMAT))
            }
        }
        b.editStartTime.setOnLongClickListener {
            update(index) { e -> e.copy(startAt = e.startAt?.toLocalDate()?.atStartOfDay(), timeSpecified = false) }
            b.editStartTime.setText("")
            true
        }
        b.editEndDate.setOnClickListener {
            pickDate(rowEvent(index).endAt?.toLocalDate() ?: rowEvent(index).startAt?.toLocalDate()) { date ->
                update(index) { e -> e.copy(endAt = date.atTime(e.endAt?.toLocalTime() ?: LocalTime.MIDNIGHT)) }
                b.editEndDate.setText(date.format(DATE_FORMAT))
            }
        }
        b.editEndDate.setOnLongClickListener {
            update(index) { e -> e.copy(endAt = null, endTimeSpecified = false) }
            b.editEndDate.setText("")
            b.editEndTime.setText("")
            true
        }
        b.editEndTime.setOnClickListener {
            val end = rowEvent(index).endAt ?: return@setOnClickListener toast("종료일을 먼저 선택하세요.")
            pickTime(if (rowEvent(index).endTimeSpecified) end.toLocalTime() else null) { time ->
                update(index) { e -> e.copy(endAt = end.toLocalDate().atTime(time), endTimeSpecified = true) }
                b.editEndTime.setText(time.format(TIME_FORMAT))
            }
        }
        b.editEndTime.setOnLongClickListener {
            update(index) { e -> e.copy(endAt = e.endAt?.toLocalDate()?.atStartOfDay(), endTimeSpecified = false) }
            b.editEndTime.setText("")
            true
        }
        return b.root
    }

    /**
     * 단일 일정 확인 화면: 작은 사진 → 일정 제목·날짜 → 카테고리 → 장소·URL·메모 순서로,
     * 카드와 겹친 제목 없이 직접 입력 화면과 비슷한 한 줄 흐름으로 만든다.
     */
    private fun applySingleLayout() {
        val box = binding.layoutReview
        val density = resources.displayMetrics.density
        binding.imageSource.layoutParams = binding.imageSource.layoutParams.apply { height = (96 * density).toInt() }
        binding.dividerEvents.visibility = View.GONE
        binding.headerEvents.visibility = View.GONE
        // 일정 카드(제목·날짜)와 추가 버튼을 안내 문구 바로 아래, 카테고리 앞으로 옮긴다
        val at = box.indexOfChild(binding.labelTitle)
        box.removeView(binding.rowsContainer)
        box.removeView(binding.btnAddEvent)
        box.addView(binding.rowsContainer, at)
        box.addView(binding.btnAddEvent, at + 1)
    }

    private fun rowEvent(index: Int): ScheduleEvent = shownRows!![index].event

    /** 화면에 그려 둔 목록과 ViewModel 상태를 함께 바꿔서, 입력할 때마다 카드를 다시 그리지 않게 한다 */
    private fun update(index: Int, change: (ScheduleEvent) -> ScheduleEvent) {
        val rows = shownRows ?: return
        val changed = change(rows[index].event)
        shownRows = rows.mapIndexed { i, row -> if (i == index) row.copy(event = changed, edited = true) else row }
        viewModel.revise(index, changed)
    }

    // ---------- 저장 ----------
    private fun save(state: ImportState) {
        val picked = state.rows.withIndex().filter { it.value.selected }
        when {
            picked.any { it.value.event.title.isBlank() } -> return toast("일정 이름을 입력하세요.")
            picked.any { it.value.event.startAt == null } -> return toast("시작일을 선택하세요.")
            state.destination == Destination.EXISTING && state.activityId == null -> return toast("추가할 활동을 선택하세요.")
        }
        // 화면 아래의 장소·URL·메모와 분류를 선택한 일정에 반영한다 (일정에 이미 값이 있으면 그대로 둔다)
        val place = binding.editPlace.text.toString().trim().ifBlank { null }
        val link = binding.editLink.text.toString().trim().ifBlank { null }
        val memo = binding.editMemo.text.toString().trim().ifBlank { null }
        // 사용자가 칸을 직접 고쳤으면 그 값을 모든 일정에 쓰고, 그대로면 일정마다 인식한 값을 쓴다
        val placeEdited = place != null && place != prefillPlace
        val memoEdited = memo != null && memo != prefillMemo
        // 기존 활동에 넣는 일정은 그 활동의 카테고리를 쓴다
        val category = targetFolder(state)?.category ?: state.category
        reopensActivity = targetFolder(state)?.status == ActivityStatus.COMPLETED && picked.isNotEmpty()
        picked.forEach { (index, row) ->
            val e = row.event
            viewModel.revise(index, e.copy(
                place = if (placeEdited) place else e.place ?: place,
                link = e.link ?: link,
                memo = if (memoEdited) memo else e.memo ?: memo,
                category = category,
            ))
        }
        lifecycleScope.launch {
            val extra = try {
                if (state.destination == Destination.STANDALONE) emptyList()
                else pending.map { buildMaterial(it.uri, it.isImage) }
            } catch (e: Exception) {
                return@launch toast("자료를 가져오지 못했어요.")
            }
            viewModel.save(extra)
        }
    }

    private fun addPending(item: Pending) {
        pending += item
        showPending()
    }

    /** 고른 자료를 한 줄씩 보여 준다. ✕ 를 누르면 뺀다 */
    private fun showPending() {
        val box = binding.layoutMaterials
        box.removeAllViews()
        val density = resources.displayMetrics.density
        pending.forEach { item ->
            val row = android.widget.LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, (8 * density).toInt(), 0, 0)
                addView(android.widget.TextView(context).apply {
                    text = (if (item.isImage) "사진 · " else "파일 · ") + item.name
                    textSize = 13f
                    setTextColor(android.graphics.Color.parseColor("#555555"))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(android.widget.TextView(context).apply {
                    text = "✕"
                    textSize = 16f
                    setTextColor(android.graphics.Color.GRAY)
                    setPadding((12 * density).toInt(), 0, 0, 0)
                    contentDescription = "자료 빼기"
                    setOnClickListener { pending.remove(item); showPending() }
                })
            }
            box.addView(row)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
