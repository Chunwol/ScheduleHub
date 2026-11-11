package com.moa.schedulehub

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityScheduleEditBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.Calendar

/** 일정 등록·수정 화면. 일정 id 가 없으면 새로 등록한다 */
class ScheduleEditActivity : AppCompatActivity() {
    private lateinit var binding: ActivityScheduleEditBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }
    private var eventId = 0L
    private var existing: ScheduleEvent? = null
    private var filled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScheduleEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        eventId = intent.getLongExtra(ReminderContract.EXTRA_EVENT_ID, 0L)

        binding.btnBack.setOnClickListener { finish() }

        val categoryAdapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, listOf("전체") + Category.entries.map { it.label }
        )
        categoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerCategory.adapter = categoryAdapter

        binding.editStart.setOnClickListener {
            pickDate(binding.editStart) { date -> binding.editDate.setText(date) }
        }
        binding.editEnd.setOnClickListener { pickDate(binding.editEnd) }
        binding.editStartTime.setOnClickListener { pickTime(binding.editStartTime) }
        binding.editEndTime.setOnClickListener { pickTime(binding.editEndTime) }
        binding.btnSave.setOnClickListener { save() }

        // 수정이면 저장된 일정을 한 번만 채운다
        if (eventId != 0L) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    viewModel.state.collect { state ->
                        val event = state.workspace.events.firstOrNull { it.id == eventId }
                        if (event != null && !filled) {
                            filled = true
                            existing = event
                            fill(event)
                        }
                    }
                }
            }
        }
    }

    private fun fill(event: ScheduleEvent) = with(binding) {
        editTitle.setText(event.title)
        editDate.setText(event.dateText())
        editStart.setText(event.dateText())
        editStartTime.setText(if (event.timeSpecified) event.startAt?.format(TIME_FORMAT).orEmpty() else "")
        editEnd.setText(event.endAt?.format(DATE_FORMAT).orEmpty())
        editEndTime.setText(if (event.endTimeSpecified) event.endAt?.format(TIME_FORMAT).orEmpty() else "")
        editPlace.setText(event.place.orEmpty())
        editUrl.setText(event.link.orEmpty())
        editMemo.setText(event.memo.orEmpty())
        spinnerCategory.setSelection(event.category.ordinal + 1)
    }

    private fun save() = with(binding) {
        val title = editTitle.text.toString().trim()
        val startDate = parseDate(editStart.text.toString())
        val endDate = parseDate(editEnd.text.toString())
        val startTime = parseTime(editStartTime.text.toString())
        val endTime = parseTime(editEndTime.text.toString())

        val problem = when {
            title.isBlank() || editDate.text.isBlank() -> "제목과 날짜를 입력하세요."
            spinnerCategory.selectedItemPosition == 0 -> "카테고리를 선택하세요."
            eventId == 0L && (startDate == null || endDate == null) -> "시작일과 종료일을 선택하세요."
            startDate == null -> "시작일을 선택하세요."
            endDate != null && endDate.isBefore(startDate) -> "종료일은 시작일보다 빠를 수 없습니다."
            endDate == startDate && startTime != null && endTime != null && endTime.isBefore(startTime) ->
                "종료 시간은 시작 시간보다 빠를 수 없습니다."
            else -> null
        }
        if (problem != null || startDate == null) return@with toast(problem ?: "시작일을 선택하세요.")

        // 새 일정의 알림은 Moa처럼 "알림 없음"으로 시작한다
        val base = existing ?: ScheduleEvent(title = title, reminders = emptyList())
        val event = base.copy(
            title = title,
            startAt = startDate.atTime(startTime ?: LocalTime.MIDNIGHT),
            timeSpecified = startTime != null,
            endAt = endDate?.atTime(endTime ?: LocalTime.MIDNIGHT),
            endTimeSpecified = endDate != null && endTime != null,
            place = editPlace.text.toString().trim().ifBlank { null },
            link = editUrl.text.toString().trim().ifBlank { null },
            memo = editMemo.text.toString().trim().ifBlank { null },
            category = Category.entries[spinnerCategory.selectedItemPosition - 1],
        )

        btnSave.isEnabled = false
        lifecycleScope.launch {
            val error = viewModel.runWrite { saveEvent(event) }
            if (error == null) {
                toast(if (eventId == 0L) "등록되었습니다." else "수정되었습니다.")
                finish()
            } else {
                btnSave.isEnabled = true
                toast(error)
            }
        }
    }

    private fun pickDate(target: EditText, also: (String) -> Unit = {}) {
        val initial = parseDate(target.text.toString()) ?: LocalDate.now()
        DatePickerDialog(this, { _, year, month, day ->
            val text = LocalDate.of(year, month + 1, day).format(DATE_FORMAT)
            target.setText(text)
            also(text)
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
    }

    private fun pickTime(target: EditText) {
        val now = Calendar.getInstance()
        TimePickerDialog(this, { _, hour, minute ->
            target.setText("%02d:%02d".format(hour, minute))
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true).show()
    }

    private fun parseTime(text: String): LocalTime? = runCatching { LocalTime.parse(text, TIME_FORMAT) }.getOrNull()

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
