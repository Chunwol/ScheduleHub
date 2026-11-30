package com.moa.schedulehub

import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivitySourceViewBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

/** 일정을 만든 원본 사진과 인식한 원문을 보여 주는 화면 */
class SourceViewActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySourceViewBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySourceViewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        val sourceId = intent.getLongExtra("sourceId", 0L)
        val eventId = intent.getLongExtra(ReminderContract.EXTRA_EVENT_ID, 0L)

        binding.btnBack.setOnClickListener { finish() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    val source = state.workspace.sources.firstOrNull { it.id == sourceId }
                    val event = state.workspace.events.firstOrNull { it.id == eventId }
                    if (source == null && event == null) {
                        if (state.loaded) closeAsMissing("원본 자료를 찾을 수 없어요.")
                        return@collect
                    }
                    val image = source?.imageUri ?: event?.imageUri
                    binding.imageSource.visibility = if (image.isNullOrBlank()) View.GONE else View.VISIBLE
                    if (!image.isNullOrBlank()) binding.imageSource.setImageURI(Uri.parse(image))
                    val text = source?.text ?: event?.sourceText
                    binding.textSourceLabel.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
                    binding.textSource.text = text.orEmpty()
                }
            }
        }
    }
}
