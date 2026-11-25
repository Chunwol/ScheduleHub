package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityScheduleDetailBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

class ScheduleDetailActivity : AppCompatActivity() {
    private lateinit var binding: ActivityScheduleDetailBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }
    private var eventId = 0L
    private var hasSource = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScheduleDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        eventId = intent.getLongExtra(ReminderContract.EXTRA_EVENT_ID, 0L)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnEdit.setOnClickListener {
            startActivity(
                Intent(this, ScheduleEditActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
            )
        }
        binding.btnMenu.setOnClickListener { showMenu() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    state.workspace.events.firstOrNull { it.id == eventId }?.let { show(it) }
                }
            }
        }
    }

    private fun show(event: ScheduleEvent) = with(binding) {
        hasSource = !event.imageUri.isNullOrBlank() || !event.sourceText.isNullOrBlank()
        textTitle.text = event.title

        val parentId = event.activityId
        if (parentId != null && !event.activityTitle.isNullOrBlank()) {
            textActivityLink.text = "활동 · ${event.activityTitle}  ›"
            textActivityLink.visibility = android.view.View.VISIBLE
            textActivityLink.setOnClickListener {
                startActivity(Intent(this@ScheduleDetailActivity, ActivityDetailActivity::class.java).putExtra("activityId", parentId))
            }
        } else {
            textActivityLink.visibility = android.view.View.GONE
        }
        textDate.text = event.dateText()
        textCategory.text = event.category.label
        textStatus.showPhase(event.phase())

        textStart.text = "시작: " + event.startAt?.withOptionalTime(event.timeSpecified).orEmpty()
        textEnd.text = "종료: " + event.endAt?.withOptionalTime(event.endTimeSpecified).orEmpty()

        textPlace.text = "장소: " + event.place.orEmpty()
        textPlace.visibility = if (event.place.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        textUrl.text = "URL: " + event.link.orEmpty()
        textUrl.visibility = if (event.link.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        textMemo.text = "메모: " + event.memo.orEmpty()
        textMemo.visibility = if (event.memo.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        textAlarm.text = "알림: " + if (event.reminders.isEmpty()) "알림 없음"
        else event.reminders.joinToString(", ") { reminderLabel(it) }

        switchComplete.setOnCheckedChangeListener(null)
        switchComplete.isChecked = event.status == EventStatus.COMPLETED
        switchComplete.setOnCheckedChangeListener { _, checked ->
            lifecycleScope.launch {
                val error = viewModel.runWrite {
                    setEventStatus(event.id, if (checked) EventStatus.COMPLETED else EventStatus.ACTIVE)
                }
                toast(error ?: "상태가 변경되었습니다.")
            }
        }
    }

    private fun showMenu() {
        val menu = PopupMenu(this, binding.btnMenu, Gravity.END, 0, R.style.MoaPopupStyle)
        menu.menuInflater.inflate(R.menu.menu_schedule, menu.menu)
        if (hasSource) menu.menu.add(0, MENU_SOURCE, 0, "원본 보기")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menuAlarm -> startActivity(
                    Intent(this, AlarmSettingsActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
                )
                R.id.menuDelete -> confirmDelete()
                MENU_SOURCE -> startActivity(
                    Intent(this, SourceViewActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
                )
            }
            true
        }
        menu.show()
    }

    private fun confirmDelete() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("정말 삭제하시겠습니까?")
            .setMessage("삭제된 데이터는 되돌릴 수 없습니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("확인") { _, _ ->
                lifecycleScope.launch {
                    val error = viewModel.runWrite { deleteEvent(eventId) }
                    toast(error ?: "삭제되었습니다.")
                    if (error == null) finish()
                }
            }
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = 16f * resources.displayMetrics.density
        })
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.DKGRAY)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.rgb(227, 78, 78))
    }

    private companion object {
        const val MENU_SOURCE = 1001
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
