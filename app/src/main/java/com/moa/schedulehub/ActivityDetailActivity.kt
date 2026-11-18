package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.ActivityDetail
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.activityDetail
import com.moa.schedulehub.core.model.dday
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityActivityDetailBinding
import com.moa.schedulehub.databinding.ItemCalendarEventBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import com.moa.schedulehub.widget.ddayColor
import com.moa.schedulehub.widget.ddayText
import kotlinx.coroutines.launch

/** 활동 상세. 일정 / 정보 / 자료 세 탭과 완료·수정·삭제 메뉴 */
class ActivityDetailActivity : AppCompatActivity() {
    private enum class Tab { EVENTS, INFO, SOURCES }

    private lateinit var binding: ActivityActivityDetailBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }
    private var activityId = 0L
    private var tab = Tab.EVENTS
    private var detail: ActivityDetail? = null
    private var deleting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityActivityDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        activityId = intent.getLongExtra(EXTRA_ACTIVITY_ID, 0L)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnMenu.setOnClickListener(::showMenu)
        binding.tabEvents.setOnClickListener { show(Tab.EVENTS) }
        binding.tabInfo.setOnClickListener { show(Tab.INFO) }
        binding.tabSources.setOnClickListener { show(Tab.SOURCES) }
        binding.btnAddSource.setOnClickListener {
            startActivity(Intent(this, ImportActivity::class.java).putExtra(EXTRA_ACTIVITY_ID, activityId))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // 지워졌거나 없는 활동이면 닫는다. 목록을 아직 읽기 전(빈 상태)에는 기다린다
                    val found = state.workspace.activityDetail(activityId)
                    if (found == null) {
                        if (deleting || state.workspace.activities.isNotEmpty()) finish()
                        return@collect
                    }
                    detail = found
                    bind(found, state.now)
                }
            }
        }
    }

    private fun show(value: Tab) {
        tab = value
        detail?.let { bindContent(it, viewModel.state.value.now) }
    }

    private fun bind(d: ActivityDetail, now: java.time.LocalDateTime) {
        val a = d.activity
        binding.textTitle.text = a.title
        binding.textMeta.text = "${a.category.label} · ${a.status.label}"
        val next = d.events.filter { !it.phase(now).isFinished }.minByOrNull { it.startAt ?: java.time.LocalDateTime.MAX }
        binding.textNext.text = if (next != null) "다음 일정  ${next.title}" else "다음 일정 없음"
        val dday = if (a.status == ActivityStatus.ACTIVE) next?.dday(now.toLocalDate()) else null
        binding.textDday.visibility = if (dday == null || dday.days < 0) View.GONE else View.VISIBLE
        if (dday != null) {
            binding.textDday.text = ddayText(dday)
            binding.textDday.setTextColor(ddayColor(dday))
        }
        bindContent(d, now)
    }

    private fun bindContent(d: ActivityDetail, now: java.time.LocalDateTime) {
        listOf(binding.tabEvents to Tab.EVENTS, binding.tabInfo to Tab.INFO, binding.tabSources to Tab.SOURCES).forEach { (view, value) ->
            view.isSelected = tab == value
            view.setTextColor(if (view.isSelected) Color.rgb(120, 179, 220) else Color.GRAY)
        }
        val box = binding.content
        box.removeAllViews()
        when (tab) {
            Tab.EVENTS -> if (d.events.isEmpty()) box.addView(note("등록된 일정이 없어요.\n아래 버튼으로 자료나 공지를 추가해 보세요.")) else d.events.forEach { event ->
                val row = ItemCalendarEventBinding.inflate(LayoutInflater.from(this), box, false)
                row.textTitle.text = event.title
                val phase = event.phase(now)
                row.textRange.text = event.rangeText() + if (phase == EventPhase.UPCOMING) "" else " · ${phase.label}"
                row.textPlace.text = event.place.orEmpty()
                row.rowPlace.visibility = if (event.place.isNullOrBlank()) View.GONE else View.VISIBLE
                row.viewColor.background = GradientDrawable().apply {
                    cornerRadius = 10f * resources.displayMetrics.density
                    setColor(d.activity.category.pastel())
                }
                row.root.setOnClickListener {
                    startActivity(Intent(this, ScheduleDetailActivity::class.java).putExtra(ReminderContract.EXTRA_EVENT_ID, event.id))
                }
                box.addView(row.root)
            }
            Tab.INFO -> {
                box.addView(label("활동 메모"))
                box.addView(body(d.activity.memo.ifBlank { "메모가 없어요." }))
                box.addView(label("장소"))
                box.addView(body(d.activity.place?.takeIf { it.isNotBlank() } ?: "장소가 없어요."))
                box.addView(outlineButton("정보 수정") { askEdit(d) })
            }
            Tab.SOURCES -> {
                box.addView(label("등록한 자료 ${d.sources.size}개"))
                if (d.sources.isEmpty()) box.addView(note("등록한 자료가 없어요."))
                d.sources.forEach { source ->
                    val row = TextView(this).apply {
                        text = "${source.title}\n${source.createdAt.format(DATE_FORMAT)} 저장"
                        setTextColor(Color.parseColor("#222222"))
                        textSize = 14f
                        setLineSpacing(dp(3).toFloat(), 1f)
                        setPadding(dp(20), dp(12), dp(20), dp(12))
                        setOnClickListener {
                            startActivity(Intent(this@ActivityDetailActivity, SourceViewActivity::class.java).putExtra(EXTRA_SOURCE_ID, source.id))
                        }
                    }
                    box.addView(row)
                }
            }
        }
    }

    private fun showMenu(anchor: View) {
        val d = detail ?: return
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, if (d.activity.status == ActivityStatus.ACTIVE) "활동 완료" else "진행 중으로 되돌리기")
        menu.menu.add(0, 2, 1, "정보 수정")
        menu.menu.add(0, 3, 2, "활동 삭제")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> toggleStatus(d)
                2 -> askEdit(d)
                else -> askDelete(d)
            }
            true
        }
        menu.show()
    }

    private fun toggleStatus(d: ActivityDetail) {
        if (d.activity.status == ActivityStatus.ACTIVE) {
            AlertDialog.Builder(this)
                .setTitle("활동을 완료할까요?")
                .setMessage("이 활동의 모든 일정도 완료 상태로 바뀌어요.")
                .setNegativeButton("취소", null)
                .setPositiveButton("완료") { _, _ -> viewModel.setActivityStatus(d.activity.id, ActivityStatus.COMPLETED) }
                .show()
        } else {
            viewModel.setActivityStatus(d.activity.id, ActivityStatus.ACTIVE)
        }
    }

    private fun askEdit(d: ActivityDetail) {
        fun field(hint: String, value: String, lines: Int = 1) = EditText(this).apply {
            this.hint = hint
            setText(value)
            if (lines == 1) setSingleLine() else { minLines = lines; gravity = android.view.Gravity.TOP }
        }
        val name = field("활동 이름", d.activity.title)
        val place = field("장소", d.activity.place.orEmpty())
        val memo = field("메모", d.activity.memo, 3)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(name); addView(place); addView(memo)
        }
        AlertDialog.Builder(this)
            .setTitle("정보 수정")
            .setView(box)
            .setNegativeButton("취소", null)
            .setPositiveButton("저장") { _, _ ->
                viewModel.saveActivity(
                    d.activity.copy(title = name.text.toString(), place = place.text.toString().trim().ifEmpty { null }, memo = memo.text.toString().trim())
                )
            }
            .show()
    }

    private fun askDelete(d: ActivityDetail) {
        AlertDialog.Builder(this)
            .setTitle("활동을 삭제할까요?")
            .setMessage("이 활동의 모든 일정과 자료가 함께 삭제돼요. 되돌릴 수 없어요.")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ ->
                deleting = true
                lifecycleScope.launch {
                    viewModel.runWrite { deleteActivity(d.activity.id) }
                    finish()
                }
            }
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#222222"))
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(20), dp(16), dp(20), dp(4))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#555555"))
        textSize = 14f
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(dp(20), 0, dp(20), dp(4))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.parseColor("#9CA3AF"))
        textSize = 14f
        setLineSpacing(dp(4).toFloat(), 1f)
        setPadding(dp(20), dp(40), dp(20), dp(40))
    }

    private fun outlineButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.rgb(120, 179, 220))
        textSize = 14f
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.rgb(120, 179, 220))
            setColor(Color.WHITE)
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
            setMargins(dp(20), dp(16), dp(20), 0)
        }
        setOnClickListener { onClick() }
    }
}
