
package com.moa.schedulehub

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.databinding.ActivityActivityAddBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

/**
 * 이미 만든 활동의 정보(제목·카테고리·장소·메모)를 고치는 화면.
 * 활동은 하단 + 버튼의 문서 촬영·사진 선택으로만 만들고, 자료는 활동 상세의 자료 탭에서 붙인다.
 */
class ActivityAddActivity : AppCompatActivity() {

    // 입력칸 바깥을 누르면 키보드를 내린다
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        hideKeyboardOnOutsideTouch(ev)
        return super.dispatchTouchEvent(ev)
    }

    private lateinit var binding: ActivityActivityAddBinding

    // 활동 데이터를 관리하는 ViewModel 생성
    private val viewModel by lazy {
        ViewModelProvider(
            this,
            WorkspaceFactory(application)
        )[WorkspaceViewModel::class.java]
    }

    private var saving = false
    private var filled = false
    private var dirty = false

    // 고칠 활동의 id. 없으면 열 이유가 없으므로 바로 닫는다
    private val editId by lazy { intent.getLongExtra("activityId", 0L) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityActivityAddBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        if (editId == 0L) {
            finish()
            return
        }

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

        // 고치다 만 내용이 있으면 나가기 전에 한 번 묻는다
        guardLeave(binding.btnBack) {
            val saved = viewModel.state.value.workspace.activities.firstOrNull { it.id == editId }
            dirty || (filled && saved != null && binding.spinnerCategory.selectedItemPosition != saved.category.ordinal)
        }
        listOf(binding.editTitle, binding.editPlace, binding.editMemo).forEach {
            it.doAfterTextChanged { dirty = true }
        }
        binding.btnAdd.setOnClickListener { saveActivity() }

        // 저장소 상태가 올라오면 고칠 활동의 현재 값을 한 번만 채운다 (열자마자는 아직 비어 있다)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (filled) return@collect
                    val current = state.workspace.activities.firstOrNull { it.id == editId }
                    if (current == null) {
                        if (state.loaded) closeAsMissing("삭제된 활동이에요.")
                        return@collect
                    }
                    filled = true
                    binding.editTitle.setText(current.title)
                    binding.editPlace.setText(current.place.orEmpty())
                    binding.editMemo.setText(current.memo)
                    binding.spinnerCategory.setSelection(categories.indexOf(current.category))
                    dirty = false // 기존 값을 채운 것은 사용자가 고친 것이 아니다
                }
            }
        }
    }

    // 입력값을 확인하고 기존 활동에 덮어쓴다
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

        val base = viewModel.state.value.workspace.activities.firstOrNull { it.id == editId }
            ?: return finish()
        val activity = base.copy(
            title = title,
            category = Category.entries[binding.spinnerCategory.selectedItemPosition],
            place = if (place.isEmpty()) null else place,
            memo = memo
        )

        saving = true
        binding.btnAdd.isEnabled = false
        lifecycleScope.launch {
            val error = viewModel.runWrite { saveActivity(activity) }
            if (error == null) {
                Toast.makeText(this@ActivityAddActivity, "수정되었습니다.", Toast.LENGTH_SHORT).show()
                finish()
            } else {
                Toast.makeText(this@ActivityAddActivity, error, Toast.LENGTH_SHORT).show()
                saving = false
                binding.btnAdd.isEnabled = true
            }
        }
    }
}
