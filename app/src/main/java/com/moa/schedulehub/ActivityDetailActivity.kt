package com.moa.schedulehub

import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.moa.schedulehub.core.model.ActivityDetail
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.activityDetail
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityActivityDetailBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

class ActivityDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityActivityDetailBinding
    private lateinit var adapter: ActivityScheduleAdapter
    private lateinit var sourceAdapter: ActivityDataAdapter

    private val viewModel by lazy {
        ViewModelProvider(
            this,
            WorkspaceFactory(application)
        )[WorkspaceViewModel::class.java]
    }

    private var activityId = 0L
    private var tab = 0
    private var deleting = false

    // color.xml에서 가져오는게 더 간결하지만 kt파일간 색상 조정을 한번에 하고 싶어 작성
    private val blue = Color.rgb(120, 179, 220)
    private val red = Color.rgb(227, 78, 78)
    private val gray = Color.rgb(119, 119, 119)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityActivityDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        activityId = intent.getLongExtra("activityId", 0L)

        if (activityId == 0L) {
            finish()
            return
        }

        // 활동에 속한 세부 일정 표시
        adapter = ActivityScheduleAdapter { event ->
            val intent = Intent(
                this,
                ScheduleDetailActivity::class.java
            )
            intent.putExtra(
                ReminderContract.EXTRA_EVENT_ID,
                event.id
            )
            startActivity(intent)
        }

        binding.recyclerSchedule.layoutManager =
            LinearLayoutManager(this)
        adapter.onLongClick = { event ->
            showItemMenu(
                event.title, "이 일정이 삭제되며 되돌릴 수 없습니다.",
                onEdit = {
                    startActivity(
                        Intent(this, ScheduleEditActivity::class.java)
                            .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
                    )
                },
                onDelete = {
                    lifecycleScope.launch {
                        val error = viewModel.runWrite { deleteEvent(event.id) }
                        Toast.makeText(this@ActivityDetailActivity, error ?: "삭제되었습니다.", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
        binding.recyclerSchedule.adapter = adapter

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnMenu.setOnClickListener {
            showMenu()
        }

        // 상위 활동의 카테고리 변경
        binding.textCategory.setOnClickListener {
            showCategoryDialog()
        }

        binding.toggleActive.setOnClickListener { requestStatus(ActivityStatus.ACTIVE) }
        binding.toggleDone.setOnClickListener { requestStatus(ActivityStatus.COMPLETED) }

        listOf("일정", "상세 정보", "자료").forEach { title ->
            binding.activityDetailTabLayout.addTab(binding.activityDetailTabLayout.newTab().setText(title))
        }
        binding.activityDetailTabLayout.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) = showTab(tab.position)
            override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
            override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
        })
        sourceAdapter = ActivityDataAdapter { source ->
            val uri = source.attachmentUri
            if (uri != null && PdfViewActivity.isPdf(source.attachmentMime, uri)) {
                startActivity(
                    Intent(this, PdfViewActivity::class.java)
                        .putExtra(PdfViewActivity.EXTRA_URI, uri)
                        .putExtra(PdfViewActivity.EXTRA_TITLE, source.title)
                )
            } else if (uri != null) {
                com.moa.schedulehub.feature.schedule.workspace.DocumentOpener.openIntent(this, uri, source.attachmentMime)
                    .onSuccess { intent ->
                        runCatching { startActivity(intent) }.onFailure {
                            Toast.makeText(this, "파일을 열 수 있는 앱이 없습니다.", Toast.LENGTH_SHORT).show()
                        }
                    }.onFailure { Toast.makeText(this, "자료 파일을 열 수 없습니다.", Toast.LENGTH_SHORT).show() }
            } else {
                startActivity(Intent(this, SourceViewActivity::class.java).putExtra("sourceId", source.id))
            }
        }
        binding.recyclerSource.layoutManager = LinearLayoutManager(this)
        binding.recyclerSource.adapter = sourceAdapter
        binding.activityEmptyData.acEmptyIcon.setImageResource(R.drawable.ac_no_file)
        binding.activityEmptyData.acEmptyTitle.text = "등록된 자료가 없습니다."
        binding.activityEmptyData.acEmptyDescription.text = "사진, 텍스트 또는 파일로 자료를 추가해보세요!"
        binding.btnEditInfo.setOnClickListener {
            startActivity(Intent(this, ActivityAddActivity::class.java).putExtra("activityId", activityId))
        }

        // 현재 활동 안에 일정 추가: 문서 촬영·사진 선택(자동 인식) 또는 직접 입력
        binding.btnAddSchedule.setOnClickListener {
            showAddSheet(activityId)
        }
        binding.btnAddSource.setOnClickListener {
            showSourceDialog()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->

                    val detail = state.workspace.activityDetail(activityId)

                    if (detail != null) {
                        showDetail(detail)
                    } else if (state.loaded && !deleting) {
                        closeAsMissing("삭제된 활동이에요.")
                    }
                }
            }
        }

        showTab(0)
    }

    //  실제 활동 정보 표시
    private fun showDetail(detail: ActivityDetail) {
        val activity = detail.activity

        binding.textTitle.text = activity.title
        binding.textCategory.text = activity.category.label
        val (backgroundColor, textColor) =
        when (activity.category.label) {
            "학교생활" -> "#C9D8ED" to "#405D86"
            "공모전" -> "#F8EDB4" to "#8A7828"
            "대회" -> "#FCE1C5" to "#99672F"
            "취업" -> "#CDEEDC" to "#3C8160"
            "동아리" -> "#E7DAFA" to "#805EB0"
            else -> "#E8EAED" to "#666666"
        }
        
        binding.textCategory.background =
            rounded(Color.parseColor(backgroundColor), 20)
        
        binding.textCategory.setTextColor(
            Color.parseColor(textColor)
        )
        showStatus(activity.status)

        binding.textPlace.text =
            activity.place?.takeIf { it.isNotBlank() }
                ?: "등록된 장소가 없습니다."

        binding.textMemo.text =
            activity.memo.ifBlank {
                "등록된 메모가 없습니다."
            }

        binding.textScheduleCount.text =
            "전체 일정 ${detail.events.size}개"

        binding.textSourceCount.text =
            "등록된 자료 ${detail.sources.size}개"

        binding.textInfoName.text = activity.title
        binding.textInfoCategory.text = activity.category.label
        binding.emptySchedule.root.visibility = if (detail.events.isEmpty()) View.VISIBLE else View.GONE
        binding.recyclerSchedule.visibility = if (detail.events.isEmpty()) View.GONE else View.VISIBLE
        binding.activityEmptyData.root.visibility = if (detail.sources.isEmpty()) View.VISIBLE else View.GONE
        binding.recyclerSource.visibility = if (detail.sources.isEmpty()) View.GONE else View.VISIBLE
        binding.ActivityDetailPlaceTitle.visibility = if (activity.place.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.textPlace.visibility = binding.ActivityDetailPlaceTitle.visibility
        binding.ActivityDetailMemoTitle.visibility = if (activity.memo.isBlank()) View.GONE else View.VISIBLE
        binding.textMemo.visibility = binding.ActivityDetailMemoTitle.visibility
        sourceAdapter.submitList(detail.sources)
        adapter.update(detail.events)
    }

    // 일정 / 상세 정보 / 자료 탭 전환
    private fun showTab(selected: Int) {
        tab = selected

        binding.layoutSchedule.visibility =
            if (tab == 0) View.VISIBLE else View.GONE

        binding.layoutInfo.visibility =
            if (tab == 1) View.VISIBLE else View.GONE

        binding.layoutSource.visibility =
            if (tab == 2) View.VISIBLE else View.GONE

    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun rounded(
        color: Int,
        radius: Int,
        stroke: Int? = null
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(color)

            if (stroke != null) {
                setStroke(dp(1), stroke)
            }
        }
    }
    // 일정 상세와 같은 모양의 ⋮ 메뉴
    private fun showMenu() {
        showPopupMenu(
            binding.btnMenu,
            listOf(
                MenuRow("삭제", android.R.drawable.ic_menu_delete, red) { showDeleteDialog() },
            )
        )
    }
    private fun showConfirmDialog(
        title: String,
        message: String,
        confirmLabel: String,
        confirmColor: Int,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.WHITE, 14)
            // 아래쪽 버튼이 카드의 둥근 모서리 밖으로 삐져나오지 않게 한다
            clipToOutline = true
        }

        val titleView = TextView(this).apply {
            text = title
            textSize = 16f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            setPadding(dp(16), dp(24), dp(16), 0)
        }

        content.addView(titleView)

        val messageView = TextView(this).apply {
            text = message
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(gray)
            setPadding(
                dp(20),
                dp(14),
                dp(20),
                dp(22)
            )
        }

        content.addView(messageView)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val cancel = TextView(this).apply {
            text = "취소"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.DKGRAY)
            setBackgroundColor(Color.rgb(245, 245, 245))
            isClickable = true
        }

        val confirm = TextView(this).apply {
            text = confirmLabel
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(confirmColor)
            isClickable = true
        }

        buttons.addView(
            cancel,
            LinearLayout.LayoutParams(
                0,
                dp(48),
                1f
            )
        )

        buttons.addView(
            confirm,
            LinearLayout.LayoutParams(
                0,
                dp(48),
                1f
            )
        )

        content.addView(buttons)

        cancel.setOnClickListener {
            dialog.dismiss()
        }

        confirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }

        dialog.setContentView(content)
        dialog.show()

        dialog.window?.apply {
            setBackgroundDrawable(
                ColorDrawable(Color.TRANSPARENT)
            )
            setGravity(Gravity.CENTER)
            setLayout(
                resources.displayMetrics.widthPixels - dp(64),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply {
                dimAmount = 0.65f
            }
        }
    }

    /** 진행 중 | 완료 토글 표시. 지금 상태 쪽 칸만 색을 갖는다 */
    private fun showStatus(status: ActivityStatus) {
        val done = status == ActivityStatus.COMPLETED
        styleSegment(binding.toggleActive, !done, R.color.state_ongoing, R.color.state_ongoing_bg)
        styleSegment(binding.toggleDone, done, R.color.state_completed, R.color.state_completed_bg)
    }

    private fun styleSegment(view: TextView, selected: Boolean, textColor: Int, backgroundColor: Int) {
        if (selected) {
            view.setTextColor(getColor(textColor))
            view.background = rounded(getColor(backgroundColor), 14)
        } else {
            view.setTextColor(Color.rgb(138, 148, 160))
            view.background = null
        }
    }

    /** 토글을 눌렀을 때. 완료로 바꾸는데 안 끝난 일정이 있으면 전체 완료할지 한 번 묻는다 */
    private fun requestStatus(target: ActivityStatus) {
        val detail = viewModel.state.value.workspace.activityDetail(activityId) ?: return
        if (detail.activity.status == target) return

        val open = detail.events.count { it.status != EventStatus.COMPLETED }
        if (target == ActivityStatus.COMPLETED && open > 0) {
            showConfirmDialog(
                "아직 완료하지 않은 일정이 ${open}개 있어요",
                "모두 완료 처리하고\n활동을 완료할까요?",
                "전체 완료",
                blue
            ) { changeStatus(target) }
        } else {
            changeStatus(target)
        }
    }

    private fun changeStatus(target: ActivityStatus) {
        // 진행 중으로 되돌려도 하위 일정은 완료로 남는다. 그 사실을 알려 준다
        val keepsDone = target == ActivityStatus.ACTIVE &&
            viewModel.state.value.workspace.activityDetail(activityId)
                ?.events?.any { it.status == EventStatus.COMPLETED } == true

        lifecycleScope.launch {
            val error = viewModel.runWrite { setActivityStatus(activityId, target) }
            val message = error ?: when {
                target == ActivityStatus.COMPLETED -> "활동을 완료했어요."
                keepsDone -> "진행 중으로 바꿨어요. 일정은 완료 상태로 남아 있어요."
                else -> "진행 중으로 바꿨어요."
            }
            Toast.makeText(this@ActivityDetailActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDeleteDialog() {
        showDeleteConfirm("이 활동에 포함된 모든 일정과 자료가 함께 삭제되며 되돌릴 수 없습니다.") {
            deleting = true
            lifecycleScope.launch {
                val error = viewModel.runWrite { deleteActivity(activityId) }
                deleting = error == null
                toast(error ?: "삭제되었습니다.")
                if (error == null) finish()
            }
        }
    }

    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) attachMaterial(uri, true)
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachMaterial(uri, false)
    }

    /** 이 활동의 자료로 사진·파일을 붙인다. 일정 추출 없이 보관만 한다 */
    private fun showSourceDialog() {
        showSheet(
            "자료 추가",
            listOf(
                SheetItem(R.drawable.photo_icon, "사진 선택") {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                SheetItem(R.drawable.file_ic, "파일 선택") { filePicker.launch(MATERIAL_FILE_TYPES) },
            ),
        )
    }

    private fun attachMaterial(uri: Uri, isImage: Boolean) {
        lifecycleScope.launch {
            try {
                val material = buildMaterial(uri, isImage)
                val error = viewModel.runWrite { addSources(activityId, listOf(material)) }
                toast(error ?: "자료를 추가했어요.")
            } catch (e: Exception) {
                toast(e.message ?: "자료를 추가하지 못했어요")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // 상위 활동의 카테고리 변경
    private fun showCategoryDialog() {
        val activity = viewModel.state.value.workspace.activities
            .firstOrNull { it.id == activityId }
            ?: return

        val categories = Category.entries
        val items = categories.map {
            it.label
        }.toTypedArray()

        val selected = categories.indexOf(activity.category)

        AlertDialog.Builder(this)
            .setTitle("카테고리 변경")
            .setSingleChoiceItems(
                items,
                selected
            ) { dialog, which ->
                val category = categories[which]

                if (category != activity.category) {
                    lifecycleScope.launch {
                        val error = viewModel.runWrite { saveActivity(activity.copy(category = category)) }
                        toast(error ?: "카테고리를 바꿨어요.")
                    }
                }

                dialog.dismiss()
            }
            .setNegativeButton("취소", null)
            .create()
            .showRounded()
    }
}
