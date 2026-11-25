
package com.moa.schedulehub

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import android.net.Uri
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.databinding.ActivityActivityAddBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

class ActivityAddActivity : AppCompatActivity() {

    private lateinit var binding: ActivityActivityAddBinding

    // 활동 데이터를 관리하는 ViewModel 생성
    private val viewModel by lazy {
        ViewModelProvider(
            this,
            WorkspaceFactory(application)
        )[WorkspaceViewModel::class.java]
    }

    // 활동과 함께 붙일 자료(사진·파일). 저장할 때 앱 저장소로 복사한다
    private class Pending(val uri: Uri, val isImage: Boolean, val name: String)
    private val pending = mutableListOf<Pending>()

    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) addPending(Pending(uri, true, displayName(uri) ?: "사진 ${pending.size + 1}"))
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addPending(Pending(uri, false, displayName(uri) ?: "파일 ${pending.size + 1}"))
    }

    private var saving = false
    private var started = false
    private var lastId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityActivityAddBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        // 카테고리 목록을 Spinner에 표시
        val categories = Category.entries

        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            categories.map { it.label }
        )

        adapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        )

        binding.spinnerCategory.adapter = adapter

        binding.btnPickPhoto.setOnClickListener {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        binding.btnPickFile.setOnClickListener { filePicker.launch(MATERIAL_FILE_TYPES) }

        binding.btnBack.setOnClickListener {
            finish()
        }

        // 활동 추가 버튼
        binding.btnAdd.setOnClickListener {
            saveActivity()
        }

        // 저장 상태를 관찰하고 성공 또는 실패 처리
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->

                    if (!saving) return@collect

                    if (state.saving) {
                        started = true
                    }

                    if (started && !state.saving) {

                        if (state.error != null) {
                            Toast.makeText(
                                this@ActivityAddActivity,
                                state.error,
                                Toast.LENGTH_SHORT
                            ).show()

                            saving = false
                            started = false
                            binding.btnAdd.isEnabled = true

                        } else if (state.lastSavedActivityId != lastId) {
                            Toast.makeText(
                                this@ActivityAddActivity,
                                "활동이 추가되었습니다.",
                                Toast.LENGTH_SHORT
                            ).show()

                            finish()
                        }
                    }
                }
            }
        }
    }

    // 입력값을 확인하고 활동 저장
    private fun saveActivity() {

        // 중복 저장 방지
        if (saving) return

        val title = binding.editTitle.text.toString().trim()
        val place = binding.editPlace.text.toString().trim()
        val memo = binding.editMemo.text.toString().trim()

        // 제목이 비어 있으면 저장 중단
        if (title.isEmpty()) {
            binding.editTitle.error = "제목을 입력하세요."
            binding.editTitle.requestFocus()
            return
        }

        // 선택한 카테고리 가져오기
        val category = Category.entries[
            binding.spinnerCategory.selectedItemPosition
        ]

        // 입력한 정보로 활동 데이터 생성
        val activity = ActivityFolder(
            title = title,
            category = category,
            place = if (place.isEmpty()) null else place,
            memo = memo
        )

        // 저장 중 버튼 비활성화
        lastId = viewModel.state.value.lastSavedActivityId
        saving = true
        started = false
        binding.btnAdd.isEnabled = false

        // 자료를 앱 저장소로 복사한 뒤 활동과 함께 저장
        lifecycleScope.launch {
            try {
                val sources = pending.map { buildMaterial(it.uri, it.isImage) }
                viewModel.saveActivity(activity, sources)
            } catch (e: Exception) {
                Toast.makeText(this@ActivityAddActivity, e.message ?: "자료를 추가하지 못했어요", Toast.LENGTH_SHORT).show()
                saving = false
                binding.btnAdd.isEnabled = true
            }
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
}
