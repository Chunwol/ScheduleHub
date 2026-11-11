package com.moa.schedulehub

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityAlarmSettingsBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 일정별 알림 설정. 시작 몇 분 전에 알릴지 하나를 고른다 */
class AlarmSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAlarmSettingsBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }

    // 라디오 버튼 → 시작 몇 분 전
    private val minutesByRadio by lazy {
        mapOf(
            R.id.radioStart to 0,
            R.id.radio10 to 10,
            R.id.radio30 to 30,
            R.id.radioHour to 60,
            R.id.radioDay to 1440,
            R.id.radioThreeDays to 4320,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAlarmSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        val eventId = intent.getLongExtra(ReminderContract.EXTRA_EVENT_ID, 0L)

        binding.btnBack.setOnClickListener { finish() }
        binding.switchAlarm.setOnCheckedChangeListener { _, checked ->
            binding.groupAlarm.visibility = if (checked) View.VISIBLE else View.GONE
        }

        // 저장된 알림을 한 번 읽어서 채운다
        lifecycleScope.launch {
            val event = viewModel.state.first { state -> state.workspace.events.any { it.id == eventId } }
                .workspace.events.first { it.id == eventId }
            val current = event.reminders.firstOrNull { it in minutesByRadio.values }
            binding.switchAlarm.isChecked = event.reminders.isNotEmpty()
            binding.groupAlarm.visibility = if (event.reminders.isNotEmpty()) View.VISIBLE else View.GONE
            binding.groupAlarm.check(minutesByRadio.entries.firstOrNull { it.value == current }?.key ?: R.id.radioStart)
        }

        binding.btnSave.setOnClickListener {
            val minutes = if (!binding.switchAlarm.isChecked) emptyList()
            else listOf(minutesByRadio[binding.groupAlarm.checkedRadioButtonId] ?: 0)
            binding.btnSave.isEnabled = false
            lifecycleScope.launch {
                val error = viewModel.runWrite { setReminders(eventId, minutes) }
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

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
