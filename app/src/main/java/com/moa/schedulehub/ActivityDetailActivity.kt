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
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.RadioButton
import android.widget.RadioGroup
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
            if (uri != null) {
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
        binding.btnEditInfo.setOnClickListener { showInfoEditor() }

        // 현재 활동 안에 세부 일정 추가
        binding.btnAddSchedule.setOnClickListener {
            val intent = Intent(
                this,
                ScheduleEditActivity::class.java
            )
            intent.putExtra("activityId", activityId)
            startActivity(intent)
        }
        binding.btnAddSource.setOnClickListener {
            showSourceDialog()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->

                    val detail = state.workspace.activityDetail(activityId)

                    if (deleting && !state.saving) {
                        if (state.error != null) {
                            deleting = false

                            Toast.makeText(
                                this@ActivityDetailActivity,
                                state.error,
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (detail == null) {
                            finish()
                            return@collect
                        }
                    }

                    if (detail != null) {
                        showDetail(detail)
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
        binding.textStatus.text = activity.status.label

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

    private fun showInfoEditor() {
        val activity = viewModel.state.value.workspace.activities.firstOrNull { it.id == activityId } ?: return
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        fun field(label: String, value: String): android.widget.EditText {
            fields.addView(TextView(this).apply { text = label })
            return android.widget.EditText(this).apply { setText(value); fields.addView(this) }
        }
        val title = field("활동 이름", activity.title)
        val category = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@ActivityDetailActivity, android.R.layout.simple_spinner_dropdown_item, Category.entries.map { it.label })
            setSelection(Category.entries.indexOf(activity.category))
        }
        fields.addView(TextView(this).apply { text = "카테고리" })
        fields.addView(category)
        val place = field("장소", activity.place.orEmpty())
        val memo = field("메모", activity.memo)
        val dialog = AlertDialog.Builder(this).setTitle("활동 정보 수정")
            .setView(android.widget.ScrollView(this).apply { addView(fields) })
            .setNegativeButton("취소", null).setPositiveButton("저장", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isBlank()) { title.error = "활동 이름을 입력해 주세요"; return@setOnClickListener }
                val selected = Category.entries[category.selectedItemPosition]
                val updated = activity.copy(title = name, category = selected,
                    place = place.text.toString().trim().ifBlank { null }, memo = memo.text.toString().trim())
                val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                saveButton.isEnabled = false
                lifecycleScope.launch {
                    viewModel.saveActivity(updated).join()
                    val error = viewModel.state.value.error
                    if (error == null) {
                        dialog.dismiss()
                    } else {
                        saveButton.isEnabled = true
                        Toast.makeText(this@ActivityDetailActivity, error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog.show()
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
    private fun showMenu() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.WHITE, 10)
            elevation = dp(6).toFloat()
        }

        val popup = PopupWindow(
            content,
            dp(176),
            WindowManager.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(
                ColorDrawable(Color.TRANSPARENT)
            )
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
        }

        fun addMenu(
            title: String,
            icon: Int,
            color: Int,
            action: () -> Unit
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                isClickable = true
                isFocusable = true
            }

            val image = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(color)
                layoutParams = LinearLayout.LayoutParams(
                    dp(22),
                    dp(22)
                ).apply {
                    marginEnd = dp(12)
                }
            }

            val text = TextView(this).apply {
                this.text = title
                textSize = 14f
                setTextColor(color)
            }

            row.addView(image)
            row.addView(text)

            content.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(48)
                )
            )

            row.setOnClickListener {
                popup.dismiss()
                action()
            }
        }

        addMenu(
            "진행 상태",
            android.R.drawable.ic_media_play,
            Color.DKGRAY
        ) {
            showStatusDialog()
        }

        content.addView(
            View(this).apply {
                setBackgroundColor(Color.rgb(231, 231, 231))
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            )
        )

        addMenu(
            "삭제",
            android.R.drawable.ic_menu_delete,
            red
        ) {
            showDeleteDialog()
        }

        popup.showAsDropDown(
            binding.btnMenu,
            -dp(132),
            -dp(4)
        )
    }
    private fun showStatusDialog() {
        val activity = viewModel.state.value.workspace.activities
            .firstOrNull { it.id == activityId }
            ?: return

        val dialog = Dialog(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(22))
            background = rounded(Color.WHITE, 24)
        }

        val handle = View(this).apply {
            background = rounded(
                Color.rgb(180, 180, 180),
                4
            )
        }

        content.addView(
            handle,
            LinearLayout.LayoutParams(
                dp(40),
                dp(4)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(24)
            }
        )

        val title = TextView(this).apply {
            text = "진행 상태 변경"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
        }

        content.addView(
            title,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(18)
            }
        )

        val group = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }

        val activeButton = RadioButton(this).apply {
            id = View.generateViewId()
            text = "진행중"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(dp(14), 0, dp(14), 0)
            buttonTintList = ColorStateList.valueOf(blue)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_LTR
            background = rounded(
                Color.rgb(248, 248, 248),
                8,
                Color.rgb(225, 225, 225)
            )
        }

        val completedButton = RadioButton(this).apply {
            id = View.generateViewId()
            text = "진행 완료"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(dp(14), 0, dp(14), 0)
            buttonTintList = ColorStateList.valueOf(blue)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_LTR
            background = rounded(
                Color.WHITE,
                8,
                Color.rgb(225, 225, 225)
            )
        }

        group.addView(
            activeButton,
            RadioGroup.LayoutParams(
                RadioGroup.LayoutParams.MATCH_PARENT,
                dp(52)
            ).apply {
                bottomMargin = dp(8)
            }
        )

        group.addView(
            completedButton,
            RadioGroup.LayoutParams(
                RadioGroup.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        group.check(
            if (activity.status == ActivityStatus.ACTIVE) {
                activeButton.id
            } else {
                completedButton.id
            }
        )

        content.addView(group)

        val changeButton = Button(this).apply {
            text = "변경"
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(blue)
        }

        content.addView(
            changeButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                topMargin = dp(20)
            }
        )

        changeButton.setOnClickListener {
            val status =
                if (group.checkedRadioButtonId == activeButton.id) {
                    ActivityStatus.ACTIVE
                } else {
                    ActivityStatus.COMPLETED
                }

            dialog.dismiss()

            if (status != activity.status) {
                confirmStatus(status)
            }
        }

        showBottomDialog(dialog, content)
    }

    private fun showBottomDialog(
        dialog: Dialog,
        content: View
    ) {
        dialog.setContentView(content)
        dialog.show()

        dialog.window?.apply {
            setBackgroundDrawable(
                ColorDrawable(Color.TRANSPARENT)
            )
            setGravity(Gravity.BOTTOM)
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply {
                dimAmount = 0.65f
            }
        }
    }

    private fun showConfirmDialog(
        title: String,
        message: String,
        confirmColor: Int,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.WHITE, 10)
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
            text = "확인"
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

    private fun confirmStatus(status: ActivityStatus) {
        val title =
            if (status == ActivityStatus.COMPLETED) {
                "완료 상태로 변경하시겠습니까?"
            } else {
                "진행 중 상태로 변경하시겠습니까?"
            }

        val message =
            if (status == ActivityStatus.COMPLETED) {
                "모든 일정도 완료 상태로 변경되며\n완료 화면으로 활동이 이동합니다."
            } else {
                "활동이 다시 진행 중 상태로 변경됩니다."
            }

        showConfirmDialog(
            title,
            message,
            blue
        ) {
            //ViewModel 통한 상태 저장
            viewModel.setActivityStatus(activityId, status)
        }
    }


    private fun showDeleteDialog() {
        showConfirmDialog(
            "정말 삭제하시겠습니까?",
            "이 활동에 포함된\n모든 일정과 자료가 함께 삭제되며\n삭제한 데이터는 되돌릴 수 없습니다.",
            red
        ) {
            deleting = true
            viewModel.deleteActivity(activityId)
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
                viewModel.addSources(activityId, listOf(buildMaterial(uri, isImage)))
            } catch (e: Exception) {
                Toast.makeText(this@ActivityDetailActivity, e.message ?: "자료를 추가하지 못했어요", Toast.LENGTH_SHORT).show()
            }
        }
    }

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
                    viewModel.saveActivity(
                        activity.copy(category = category)
                    )
                }

                dialog.dismiss()
            }
            .setNegativeButton("취소", null)
            .show()
    }
}
