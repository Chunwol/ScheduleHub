package com.moa.schedulehub

import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityAlarmSettingsBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AlarmSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlarmSettingsBinding

    private val viewModel by viewModels<WorkspaceViewModel> {
        WorkspaceFactory(application)
    }

    private val options: List<Pair<CheckBox, Int>> by lazy {
        listOf(
            binding.checkStart to 0,
            binding.check10 to 10,
            binding.check30 to 30,
            binding.checkHour to 60,
            binding.checkDay to 1440,
            binding.checkThreeDays to 4320,
        )
    }

    private var otherMinutes = emptyList<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAlarmSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        val eventId = intent.getLongExtra(
            ReminderContract.EXTRA_EVENT_ID,
            0L
        )

        binding.btnBack.setOnClickListener { finish() }

        binding.switchAlarm.setOnCheckedChangeListener { _, checked ->
            binding.groupAlarm.visibility =
                if (checked) View.VISIBLE else View.GONE
            if (checked && otherMinutes.isEmpty() && options.none { it.first.isChecked }) {
                binding.checkStart.isChecked = true
            }
        }

        lifecycleScope.launch {
            val event = viewModel.state.first { state ->
                state.workspace.events.any { it.id == eventId }
            }.workspace.events.first { it.id == eventId }

            binding.textEventTitle.text = event.title

            val saved = event.reminders.toSet()
            otherMinutes = event.reminders.filter { minutes ->
                options.none { it.second == minutes }
            }

            options.forEach { (box, minutes) -> box.isChecked = minutes in saved }
            binding.switchAlarm.isChecked = saved.isNotEmpty()
            binding.groupAlarm.visibility =
                if (saved.isNotEmpty()) View.VISIBLE else View.GONE
        }

        binding.btnSave.setOnClickListener {
            val minutes =
                if (!binding.switchAlarm.isChecked) {
                    emptyList()
                } else {
                    (options.filter { it.first.isChecked }.map { it.second } + otherMinutes)
                        .distinct()
                        .sortedDescending()
                }

            if (binding.switchAlarm.isChecked && minutes.isEmpty()) {
                toast("알림 시간을 하나 이상 선택하세요.")
                return@setOnClickListener
            }

            binding.btnSave.isEnabled = false

            lifecycleScope.launch {
                val error = viewModel.runWrite {
                    setReminders(eventId, minutes)
                }

                if (error == null) {
                    toast("알림 설정이 저장되었습니다.")
                    finish()
                } else {
                    binding.btnSave.isEnabled = true
                    toast(error)
                }
            }
        }
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
