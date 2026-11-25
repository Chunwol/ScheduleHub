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

    private val viewModel by lazy {
        ViewModelProvider(
            this,
            WorkspaceFactory(application)
        )[WorkspaceViewModel::class.java]
    }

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

    private val editId by lazy { intent.getLongExtra("activityId", 0L) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityActivityAddBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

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

        if (editId != 0L) {
            val current = viewModel.state.value.workspace.activities.firstOrNull { it.id == editId }
            if (current == null) {
                finish()
                return
            }
            binding.textHeader.text = "활동 정보 수정"
            binding.btnAdd.text = "저장"
            binding.editTitle.setText(current.title)
            binding.editPlace.setText(current.place.orEmpty())
            binding.editMemo.setText(current.memo)
            binding.spinnerCategory.setSelection(categories.indexOf(current.category))

            binding.labelMaterial.visibility = android.view.View.GONE
            binding.rowMaterialButtons.visibility = android.view.View.GONE
            binding.layoutMaterials.visibility = android.view.View.GONE
        }

        binding.btnPickPhoto.setOnClickListener {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        binding.btnPickFile.setOnClickListener { filePicker.launch(MATERIAL_FILE_TYPES) }

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnAdd.setOnClickListener {
            saveActivity()
        }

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

    private fun saveActivity() {

        if (saving) return

        val title = binding.editTitle.text.toString().trim()
        val place = binding.editPlace.text.toString().trim()
        val memo = binding.editMemo.text.toString().trim()

        if (title.isEmpty()) {
            binding.editTitle.error = "제목을 입력하세요."
            binding.editTitle.requestFocus()
            return
        }

        val category = Category.entries[
            binding.spinnerCategory.selectedItemPosition
        ]

        val base = if (editId != 0L) {
            viewModel.state.value.workspace.activities.firstOrNull { it.id == editId }
        } else null
        if (editId != 0L && base == null) return finish()
        val activity = (base ?: ActivityFolder(title = title, category = category)).copy(
            title = title,
            category = category,
            place = if (place.isEmpty()) null else place,
            memo = memo
        )

        if (editId != 0L) {
            saving = true
            binding.btnAdd.isEnabled = false
            lifecycleScope.launch {
                viewModel.saveActivity(activity).join()
                val error = viewModel.state.value.error
                if (error == null) {
                    Toast.makeText(this@ActivityAddActivity, "수정되었습니다.", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Toast.makeText(this@ActivityAddActivity, error, Toast.LENGTH_SHORT).show()
                    saving = false
                    binding.btnAdd.isEnabled = true
                }
            }
            return
        }

        lastId = viewModel.state.value.lastSavedActivityId
        saving = true
        started = false
        binding.btnAdd.isEnabled = false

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
