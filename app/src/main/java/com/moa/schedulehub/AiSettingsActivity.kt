package com.moa.schedulehub

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.moa.schedulehub.databinding.ActivityAiSettingsBinding
import com.moa.schedulehub.core.llm.LlmModelManager
import com.moa.schedulehub.core.llm.ModelOrigin
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CancellationException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle

/** 로컬/클라우드 선택과 OpenRouter 키·모델을 저장하는 간단한 설정 화면 */
class AiSettingsActivity : AppCompatActivity() {

    // 입력칸 바깥을 누르면 키보드를 내린다
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        hideKeyboardOnOutsideTouch(ev)
        return super.dispatchTouchEvent(ev)
    }
    private lateinit var binding: ActivityAiSettingsBinding
    private val modelManager: LlmModelManager get() = (application as ScheduleHubApp).modelManager
    private var importJob: Job? = null
    private val importCommitLock = Any()
    private var importCommitting = false

    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            renderModelState(modelManager.state.value)
        } else {
            importModel(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        val settings = (application as ScheduleHubApp).aiSettings
        binding.radioCloud.isChecked = settings.cloud
        binding.radioLocal.isChecked = !settings.cloud
        binding.editKey.setText(settings.apiKey)
        binding.editModel.setText(settings.model)
        showModeSection()
        binding.groupMode.setOnCheckedChangeListener { _, _ -> showModeSection() }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnModelSource.setOnClickListener { openModelSource() }
        binding.btnImportModel.setOnClickListener { confirmModelImport() }
        binding.btnCancelModelImport.setOnClickListener {
            synchronized(importCommitLock) {
                if (!importCommitting) importJob?.cancel()
            }
        }
        binding.btnDeleteModel.setOnClickListener { confirmModelDeletion() }
        renderModelState(modelManager.state.value)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                modelManager.state.collect(::renderModelState)
            }
        }
        binding.btnSave.setOnClickListener {
            val cloud = binding.radioCloud.isChecked
            val key = binding.editKey.text.toString().trim()
            if (cloud && key.isEmpty()) {
                Toast.makeText(this, "클라우드를 쓰려면 API 키를 입력하세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            settings.cloud = cloud
            settings.apiKey = key
            settings.model = binding.editModel.text.toString()
            Toast.makeText(this, "저장했어요.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun showModeSection() {
        val cloud = binding.radioCloud.isChecked
        binding.localSection.isVisible = !cloud
        binding.cloudSection.isVisible = cloud
    }

    private fun openModelSource() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_PAGE)))
        }.onFailure {
            Toast.makeText(this, "브라우저를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmModelImport() {
        AlertDialog.Builder(this)
            .setTitle("Gemma 모델 가져오기")
            .setMessage(
                "공식 Hugging Face 페이지에서 로그인과 Gemma 약관 동의 후 " +
                    "gemma3-1b-it-int4.task 파일을 직접 받아 선택해 주세요.\n\n" +
                    "Google Gemma 약관: https://ai.google.dev/gemma/terms\n\n" +
                    "선택한 파일은 크기와 SHA-256을 확인한 뒤 이 기기에 저장됩니다. " +
                    "저장 공간이 부족하거나 검증에 실패하면 기존 모델을 유지합니다. 앱은 다운로드를 대신하거나 계정 정보를 받지 않습니다."
            )
            .setPositiveButton("동의하고 파일 선택") { _, _ -> modelPicker.launch(arrayOf("*/*")) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun importModel(uri: Uri) {
        synchronized(importCommitLock) { importCommitting = false }
        importJob = lifecycleScope.launch {
            binding.modelProgress.isVisible = true
            binding.modelProgress.progress = 0
            binding.btnCancelModelImport.isVisible = true
            binding.btnImportModel.isEnabled = false
            binding.modelStatus.text = "파일 크기와 SHA-256을 확인하며 기기에 저장합니다."
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val stream = contentResolver.openInputStream(uri)
                            ?: return@withContext Result.failure(java.io.IOException("선택한 파일을 읽을 수 없습니다"))
                        stream.use {
                            modelManager.importUserModel(
                                input = it,
                                onProgress = { percent ->
                                    runOnUiThread { binding.modelProgress.progress = percent }
                                },
                                onCommitStarted = ::markModelCommitStarted,
                            )
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
                result.onSuccess {
                    Toast.makeText(this@AiSettingsActivity, "로컬 모델을 준비했어요.", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    Toast.makeText(this@AiSettingsActivity, "모델을 가져오지 못했어요: ${error.message}", Toast.LENGTH_LONG).show()
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Toast.makeText(this@AiSettingsActivity, "파일을 열지 못했어요: ${error.message}", Toast.LENGTH_LONG).show()
            } finally {
                synchronized(importCommitLock) { importCommitting = false }
                binding.modelProgress.isVisible = false
                binding.btnCancelModelImport.isVisible = false
                binding.btnImportModel.isEnabled = true
                renderModelState(modelManager.state.value)
                importJob = null
            }
        }
    }

    private fun markModelCommitStarted() {
        synchronized(importCommitLock) {
            if (importJob?.isActive != true) throw CancellationException("사용자가 모델 가져오기를 취소했습니다")
            importCommitting = true
        }
    }

    private fun confirmModelDeletion() {
        AlertDialog.Builder(this)
            .setTitle("가져온 모델 삭제")
            .setMessage("기기에서 가져온 Gemma 파일을 삭제할까요? OpenRouter 설정은 유지됩니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ ->
                lifecycleScope.launch {
                    if (modelManager.deleteImportedModel()) {
                        Toast.makeText(this@AiSettingsActivity, "모델을 삭제했어요.", Toast.LENGTH_SHORT).show()
                    }
                    renderModelState(modelManager.state.value)
                }
            }
            .show()
    }

    private fun renderModelState(state: LlmModelManager.State) {
        when (state) {
            is LlmModelManager.State.Ready -> {
                binding.modelProgress.isVisible = false
                val origin = if (state.origin == ModelOrigin.IMPORTED) "가져온 모델" else "기기에 설치된 모델"
                binding.modelStatus.text = "Gemma 3 1B 준비됨 · $origin"
                binding.btnDeleteModel.isVisible = state.origin == ModelOrigin.IMPORTED
            }
            is LlmModelManager.State.Installing -> {
                binding.modelStatus.text = "모델 준비 중 ${state.percent}%"
                binding.modelProgress.progress = state.percent
                binding.modelProgress.isVisible = true
                binding.btnCancelModelImport.isVisible = importJob != null
                binding.btnDeleteModel.isVisible = false
            }
            LlmModelManager.State.Committing -> {
                binding.modelStatus.text = "검증된 모델을 적용하고 있어요."
                binding.modelProgress.progress = 100
                binding.modelProgress.isVisible = true
                binding.btnCancelModelImport.isVisible = false
                binding.btnDeleteModel.isVisible = false
            }
            LlmModelManager.State.NotBundled -> {
                binding.modelProgress.isVisible = false
                binding.modelStatus.text = "로컬 모델이 없습니다. 모델을 가져오면 인터넷 없이 사용할 수 있어요."
                binding.btnDeleteModel.isVisible = false
            }
            is LlmModelManager.State.Failed -> {
                binding.modelProgress.isVisible = false
                binding.modelStatus.text = "모델 준비 실패: ${state.message}"
                binding.btnDeleteModel.isVisible = false
            }
            LlmModelManager.State.Unknown -> {
                binding.modelProgress.isVisible = false
                binding.modelStatus.text = "로컬 모델 상태를 확인하고 있어요."
                binding.btnDeleteModel.isVisible = false
            }
        }
    }

    private companion object {
        const val MODEL_PAGE = "https://huggingface.co/litert-community/Gemma3-1B-IT"
    }
}
