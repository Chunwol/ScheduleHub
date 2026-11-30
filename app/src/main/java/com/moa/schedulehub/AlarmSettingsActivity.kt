package com.moa.schedulehub

import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.CheckBox
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.core.reminder.ReminderPlan
import com.moa.schedulehub.databinding.ActivityAlarmSettingsBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDateTime

// 일정 시작 전 알림 시간을 설정하는 화면. 알림은 여러 개를 함께 고를 수 있다
class AlarmSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlarmSettingsBinding

    private val viewModel by viewModels<WorkspaceViewModel> {
        WorkspaceFactory(application)
    }

    // 화면의 체크 칸과 그 알림 시간(분 단위)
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

    // 이 화면에 없는 알림(다른 곳에서 직접 지정한 시간)은 저장할 때도 그대로 남긴다
    private var otherMinutes = emptyList<Int>()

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

        // 알림을 켰는데 고른 시간이 없으면 일정 시작 시간을 기본으로 고른다
        binding.switchAlarm.setOnCheckedChangeListener { _, checked ->
            binding.groupAlarm.visibility =
                if (checked) View.VISIBLE else View.GONE
            if (checked && otherMinutes.isEmpty() && options.none { it.first.isChecked }) {
                binding.checkStart.isChecked = true
            }
        }

        // 저장된 알림 설정을 화면에 표시. 읽기 전에 저장하면 알림이 지워지므로 그동안은 버튼을 막는다
        binding.btnSave.isEnabled = false
        lifecycleScope.launch {
            val event = viewModel.state.first { it.loaded }
                .workspace.events.firstOrNull { it.id == eventId }
                ?: return@launch closeAsMissing("삭제된 일정이에요.")
            binding.btnSave.isEnabled = true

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

        // 선택한 알림 시간을 저장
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

            // 저장 중 버튼 중복 클릭 방지
            binding.btnSave.isEnabled = false

            lifecycleScope.launch {
                val error = viewModel.runWrite {
                    setReminders(eventId, minutes)
                }

                if (error == null) {
                    finishSaved(eventId, minutes)
                } else {
                    binding.btnSave.isEnabled = true
                    toast(error)
                }
            }
        }
    }

    /** 저장은 됐어도 실제로 울리지 않는 경우는 알려 준다 */
    private fun finishSaved(eventId: Long, minutes: List<Int>) {
        val event = viewModel.state.value.workspace.events.firstOrNull { it.id == eventId }
        if (minutes.isEmpty() || event == null) {
            toast("알림 설정이 저장되었습니다.")
            return finish()
        }
        val upcoming = ReminderPlan.of(event.startAt, LocalDateTime.now(), event.timeSpecified, minutes).size
        val past = minutes.size - upcoming
        toast(
            when {
                event.status == EventStatus.COMPLETED -> "저장했어요. 완료한 일정은 알림이 울리지 않아요."
                upcoming == 0 -> "저장했어요. 알림 시간이 이미 지나 울리지 않아요."
                past > 0 -> "저장했어요. 이미 지난 알림 ${past}개는 울리지 않아요."
                else -> "알림 설정이 저장되었습니다."
            }
        )
        if (notificationsOn()) return finish()

        AlertDialog.Builder(this)
            .setTitle("알림이 꺼져 있어요")
            .setMessage("휴대폰 설정에서 알림을 허용해야 알림을 받을 수 있어요.")
            .setNegativeButton("닫기", null)
            .setPositiveButton("설정 열기") { _, _ ->
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                )
            }
            .setOnDismissListener { finish() }
            .create()
            .showRounded()
    }

    /** 앱 알림과 일정 알림 채널이 모두 켜져 있는지 */
    private fun notificationsOn(): Boolean {
        val manager = NotificationManagerCompat.from(this)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(ReminderContract.CHANNEL_ID)?.importance !=
            NotificationManager.IMPORTANCE_NONE
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
