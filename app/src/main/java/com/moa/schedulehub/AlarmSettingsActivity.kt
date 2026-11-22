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

// 일정 시작 전 알림 시간을 설정하는 화면
class AlarmSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlarmSettingsBinding

    private val viewModel by viewModels<WorkspaceViewModel> {
        WorkspaceFactory(application)
    }

    // 선택한 알림 시간을 분 단위로 반환
    private fun getMinutes(id: Int): Int {
        return when (id) {
            R.id.radioStart -> 0
            R.id.radio10 -> 10
            R.id.radio30 -> 30
            R.id.radioHour -> 60
            R.id.radioDay -> 1440
            R.id.radioThreeDays -> 4320
            else -> 0
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAlarmSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        // 전달받은 일정 ID 확인
        val eventId = intent.getLongExtra(
            ReminderContract.EXTRA_EVENT_ID,
            0L
        )

        binding.btnBack.setOnClickListener { finish() }

        // 알림 활성화 여부에 따라 시간 선택 영역 표시
        binding.switchAlarm.setOnCheckedChangeListener { _, checked ->
            binding.groupAlarm.visibility =
                if (checked) View.VISIBLE else View.GONE
        }

        // 저장된 알림 설정을 화면에 표시
        lifecycleScope.launch {
            val event = viewModel.state.first { state ->
                state.workspace.events.any { it.id == eventId }
            }.workspace.events.first { it.id == eventId }

            val current = event.reminders.firstOrNull {
                it == 0 || it == 10 || it == 30 ||
                        it == 60 || it == 1440 || it == 4320
            }

            binding.switchAlarm.isChecked =
                event.reminders.isNotEmpty()

            binding.groupAlarm.visibility =
                if (event.reminders.isNotEmpty()) {
                    View.VISIBLE
                } else {
                    View.GONE
                }

            val radioId = when (current) {
                0 -> R.id.radioStart
                10 -> R.id.radio10
                30 -> R.id.radio30
                60 -> R.id.radioHour
                1440 -> R.id.radioDay
                4320 -> R.id.radioThreeDays
                else -> R.id.radioStart
            }

            binding.groupAlarm.check(radioId)
        }

        // 선택한 알림 시간을 저장
        binding.btnSave.setOnClickListener {
            val minutes =
                if (!binding.switchAlarm.isChecked) {
                    emptyList()
                } else {
                    listOf(
                        getMinutes(
                            binding.groupAlarm.checkedRadioButtonId
                        )
                    )
                }

            // 저장 중 버튼 중복 클릭 방지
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
