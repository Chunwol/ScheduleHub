package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityScheduleDetailBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

/** 일정 상세 화면. 알림을 눌러도 이 화면이 열린다 */
class ScheduleDetailActivity : AppCompatActivity() {
    private lateinit var binding: ActivityScheduleDetailBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }
    private var eventId = 0L
    private var hasSource = false
    private var deleting = false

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
                    val event = state.workspace.events.firstOrNull { it.id == eventId }
                    if (event != null) show(event)
                    else if (state.loaded && !deleting) closeAsMissing("삭제된 일정이에요.")
                }
            }
        }
    }

    private fun show(event: ScheduleEvent): Unit = with(binding) {
        hasSource = !event.imageUri.isNullOrBlank() || !event.sourceText.isNullOrBlank()
        textTitle.text = event.title

        // 속한 활동이 있으면 제목을 보여 주고, 누르면 그 활동 상세로 간다
        val parentId = event.activityId
        if (parentId != null && !event.activityTitle.isNullOrBlank()) {
            textActivityLink.text = event.activityTitle
            cardActivityLink.visibility = android.view.View.VISIBLE
            cardActivityLink.setOnClickListener {
                startActivity(Intent(this@ScheduleDetailActivity, ActivityDetailActivity::class.java).putExtra("activityId", parentId))
            }
        } else {
            cardActivityLink.visibility = android.view.View.GONE
        }
        textDate.text = event.dateText()
        textCategory.text = event.category.label
        textStatus.showPhase(event.phase())

        textStart.text = "시작: " + event.startAt?.withOptionalTime(event.timeSpecified).orEmpty()
        textEnd.text = "종료: " + event.endAt?.withOptionalTime(event.endTimeSpecified).orEmpty()
        // 값이 없는 항목은 줄째로 숨긴다
        textEnd.visibility = if (event.endAt == null) android.view.View.GONE else android.view.View.VISIBLE
        textPlace.text = "장소: " + event.place.orEmpty()
        textPlace.visibility = if (event.place.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        textUrl.text = "URL: " + event.link.orEmpty()
        textUrl.visibility = if (event.link.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        // 링크는 눌러서 브라우저로 연다
        textUrl.setOnClickListener { openLink(event.link.orEmpty()) }
        textMemo.text = "메모: " + event.memo.orEmpty()
        textMemo.visibility = if (event.memo.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        textAlarm.text = "알림: " + if (event.reminders.isEmpty()) "알림 없음"
        else event.reminders.joinToString(", ") { reminderLabel(it) }

        // 화면을 갱신하다 스위치 리스너가 불리지 않게 먼저 뗀다
        switchComplete.setOnCheckedChangeListener(null)
        switchComplete.isChecked = event.status == EventStatus.COMPLETED
        switchComplete.setOnCheckedChangeListener { _, checked ->
            lifecycleScope.launch {
                val error = viewModel.runWrite {
                    setEventStatus(event.id, if (checked) EventStatus.COMPLETED else EventStatus.ACTIVE)
                }
                if (error != null) show(event) // 저장하지 못했으면 스위치를 되돌린다
                val reopened = !checked && event.activityStatus == ActivityStatus.COMPLETED
                toast(error ?: if (reopened) "활동도 진행 중으로 바꿨어요." else "상태가 변경되었습니다.")
            }
        }
    }

    // 활동 상세와 같은 모양의 ⋮ 메뉴
    private fun showMenu() {
        val rows = mutableListOf(
            MenuRow("알림 설정", android.R.drawable.ic_lock_idle_alarm) {
                startActivity(
                    Intent(this, AlarmSettingsActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
                )
            }
        )
        if (hasSource) {
            rows += MenuRow("원본 보기", android.R.drawable.ic_menu_gallery) {
                startActivity(
                    Intent(this, SourceViewActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
                )
            }
        }
        rows += MenuRow("삭제", android.R.drawable.ic_menu_delete, Color.rgb(227, 78, 78)) { confirmDelete() }
        showPopupMenu(binding.btnMenu, rows)
    }

    private fun confirmDelete() {
        showDeleteConfirm("이 일정이 삭제되며 되돌릴 수 없습니다.") {
            deleting = true
            lifecycleScope.launch {
                val error = viewModel.runWrite { deleteEvent(eventId) }
                deleting = error == null
                toast(error ?: "삭제되었습니다.")
                if (error == null) finish()
            }
        }
    }

    private fun openLink(raw: String) {
        val url = raw.trim()
        if (url.isEmpty()) return
        val uri = Uri.parse(if (url.contains("://")) url else "https://$url")
        // 포스터·QR에서 읽은 글이나 직접 입력한 글이라 intent://, file:// 같은 스킴이 올 수 있다. 웹 주소만 연다
        if (uri.scheme?.lowercase() !in setOf("http", "https")) {
            toast("링크를 열 수 없어요.")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: Exception) {
            toast("링크를 열 수 없어요.")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
