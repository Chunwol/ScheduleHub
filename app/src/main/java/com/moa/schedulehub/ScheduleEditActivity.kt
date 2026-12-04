package com.moa.schedulehub

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityScheduleEditBinding
import com.moa.schedulehub.databinding.DialogScheduleDatetimeBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.Calendar

class ScheduleEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INITIAL_DATE = "com.moa.schedulehub.EXTRA_INITIAL_DATE"
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        hideKeyboardOnOutsideTouch(ev)
        return super.dispatchTouchEvent(ev)
    }
    private lateinit var binding: ActivityScheduleEditBinding
    private val viewModel by viewModels<WorkspaceViewModel> {
        WorkspaceFactory(application)
    }

    private var eventId = 0L
    private var activityId = 0L
    private var existing: ScheduleEvent? = null
    private var filled = false
    private var dirty = false
    private var shownActivityIds: List<Long>? = null
    private var activities = listOf<com.moa.schedulehub.core.model.ActivityFolder>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityScheduleEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        eventId = intent.getLongExtra(
            ReminderContract.EXTRA_EVENT_ID,
            0L
        )
        activityId = intent.getLongExtra("activityId", 0L)

        if (eventId == 0L) {

            binding.textHeader.text = "단일 일정 추가"
            binding.labelActivity.visibility = android.view.View.GONE
            binding.spinnerActivity.visibility = android.view.View.GONE
            intent.getStringExtra(EXTRA_INITIAL_DATE)?.let(::parseDate)?.let { date ->
                val formattedDate = date.format(DATE_FORMAT)
                binding.editStart.setText(formattedDate)
                binding.editDate.setText(formattedDate)
            }
        }

        guardLeave(binding.btnBack) { dirty || selectionChanged() }
        listOf(binding.editTitle, binding.editPlace, binding.editUrl, binding.editMemo).forEach {
            it.doAfterTextChanged { dirty = true }
        }

        val categoryAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            Category.entries.map { it.label }
        )

        categoryAdapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        )

        binding.spinnerCategory.adapter = categoryAdapter

        binding.spinnerActivity.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                activityId = activities.getOrNull(position - 1)?.id ?: 0L
                applyActivityLock()
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        binding.editStart.setOnClickListener {
            pickDateTime(
                binding.editStart,
                binding.editStartTime,
                false
            )
        }

        binding.editEnd.setOnClickListener {
            pickDateTime(
                binding.editEnd,
                binding.editEndTime,
                false
            )
        }

        binding.editStartTime.setOnClickListener {
            pickDateTime(
                binding.editStart,
                binding.editStartTime,
                true
            )
        }

        binding.editEndTime.setOnClickListener {
            pickDateTime(
                binding.editEnd,
                binding.editEndTime,
                true
            )
        }

        binding.editStartTime.setOnLongClickListener { clearInputs(binding.editStartTime) }
        binding.editEndTime.setOnLongClickListener { clearInputs(binding.editEndTime) }
        binding.editEnd.setOnLongClickListener { clearInputs(binding.editEnd, binding.editEndTime) }

        binding.btnSave.setOnClickListener {
            save()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (eventId != 0L && !filled) {
                        val event = state.workspace.events
                            .firstOrNull { it.id == eventId }

                        if (event == null && state.loaded) {
                            closeAsMissing("삭제된 일정이에요.")
                            return@collect
                        }
                        if (event != null) {
                            filled = true
                            existing = event
                            fill(event)
                            dirty = false
                            activityId = event.activityId ?: activityId
                            selectActivity()
                        }
                    }
                    bindActivitySpinner(state.workspace.activities)
                }
            }
        }
    }

    private fun selectionChanged(): Boolean {
        val saved = existing ?: return false
        return activityId != (saved.activityId ?: 0L) ||
            (activityId == 0L && binding.spinnerCategory.selectedItemPosition != saved.category.ordinal)
    }

    private fun clearInputs(vararg inputs: EditText): Boolean {
        if (inputs.all { it.text.isEmpty() }) return true
        inputs.forEach { it.setText("") }
        dirty = true
        toast("지웠어요.")
        return true
    }

    private fun fill(event: ScheduleEvent) = with(binding) {
        editTitle.setText(event.title)
        editDate.setText(event.dateText())
        editStart.setText(event.dateText())

        editStartTime.setText(
            if (event.timeSpecified) {
                event.startAt?.format(TIME_FORMAT).orEmpty()
            } else {
                ""
            }
        )

        editEnd.setText(
            event.endAt?.format(DATE_FORMAT).orEmpty()
        )

        editEndTime.setText(
            if (event.endTimeSpecified) {
                event.endAt?.format(TIME_FORMAT).orEmpty()
            } else {
                ""
            }
        )

        editPlace.setText(event.place.orEmpty())
        editUrl.setText(event.link.orEmpty())
        editMemo.setText(event.memo.orEmpty())

        spinnerCategory.setSelection(
            event.category.ordinal
        )
    }

    private fun pickDateTime(
        dateInput: EditText,
        timeInput: EditText,
        showTime: Boolean
    ) {
        val picker = DialogScheduleDatetimeBinding.inflate(
            layoutInflater
        )

        var selectedDate =
            parseDate(dateInput.text.toString()) ?: LocalDate.now()

        val calendar = Calendar.getInstance().apply {
            set(
                selectedDate.year,
                selectedDate.monthValue - 1,
                selectedDate.dayOfMonth
            )
        }

        picker.calendarPicker.date = calendar.timeInMillis

        var dateTouched = false
        var timeTouched = false

        picker.calendarPicker.setOnDateChangeListener {
                _, year, month, day ->

            selectedDate = LocalDate.of(
                year,
                month + 1,
                day
            )
            dateTouched = true
        }

        val selectedTime =
            parseTime(timeInput.text.toString()) ?: LocalTime.now()

        picker.timePicker.setIs24HourView(true)
        picker.timePicker.hour = selectedTime.hour
        picker.timePicker.minute = selectedTime.minute
        picker.timePicker.setOnTimeChangedListener { _, _, _ -> timeTouched = true }

        picker.radioPicker.setOnCheckedChangeListener {
                _, checkedId ->

            if (checkedId == R.id.radioDate) {
                picker.calendarPicker.visibility = View.VISIBLE
                picker.timePicker.visibility = View.GONE
            } else {
                picker.calendarPicker.visibility = View.GONE
                picker.timePicker.visibility = View.VISIBLE
            }
        }

        if (showTime) {
            picker.radioPicker.check(R.id.radioTime)
        } else {
            picker.radioPicker.check(R.id.radioDate)
        }

        AlertDialog.Builder(this)
            .setTitle("날짜 / 시간 설정")
            .setView(picker.root)
            .setNegativeButton("취소", null)
            .setPositiveButton("확인") { _, _ ->
                dirty = true

                if (showTime || timeTouched || picker.radioTime.isChecked) {
                    val time = LocalTime.of(
                        picker.timePicker.hour,
                        picker.timePicker.minute
                    )
                    timeInput.setText(time.format(TIME_FORMAT))
                }

                if (!showTime || dateTouched) {
                    val date = selectedDate.format(DATE_FORMAT)
                    dateInput.setText(date)

                    if (dateInput === binding.editStart) {
                        binding.editDate.setText(date)
                    }
                }
            }
            .create()
            .showRounded()
    }

    private fun bindActivitySpinner(list: List<com.moa.schedulehub.core.model.ActivityFolder>) {
        val ids = list.map { it.id }
        if (ids == shownActivityIds) return
        shownActivityIds = ids
        activities = list
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, listOf("활동 없음") + list.map { it.title })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerActivity.adapter = adapter
        selectActivity()
    }

    private fun selectActivity() {
        binding.spinnerActivity.setSelection(activities.indexOfFirst { it.id == activityId } + 1)
        applyActivityLock()
    }

    private fun applyActivityLock() {
        val activity = activities.firstOrNull { it.id == activityId }
        if (activity != null) {
            binding.spinnerCategory.isEnabled = false
            binding.spinnerCategory.setSelection(activity.category.ordinal)
        } else {
            binding.spinnerCategory.isEnabled = true
        }
    }

    private fun save() = with(binding) {
        val title = editTitle.text.toString().trim()
        val startDate = parseDate(editStart.text.toString())
        val startTime = parseTime(editStartTime.text.toString())
        val endTime = parseTime(editEndTime.text.toString())

        val endDate = parseDate(editEnd.text.toString()) ?: startDate.takeIf { endTime != null }

        val activity = if (activityId != 0L) {
            viewModel.state.value.workspace.activities
                .firstOrNull { it.id == activityId }
        } else {
            null
        }

        val category = if (activityId != 0L) {
            activity?.category
        } else {
            Category.entries.getOrNull(
                spinnerCategory.selectedItemPosition
            )
        }

        val problem = when {
            title.isBlank() || editDate.text.isBlank() ->
                "제목과 날짜를 입력하세요."

            activityId != 0L && activity == null ->
                "연결된 활동을 찾을 수 없습니다."

            category == null ->
                "카테고리를 선택하세요."

            startDate == null ->
                "시작일을 선택하세요."

            endDate != null && endDate.isBefore(startDate) ->
                "종료일은 시작일보다 빠를 수 없습니다."

            endDate == startDate &&
                    startTime != null &&
                    endTime != null &&
                    endTime.isBefore(startTime) ->
                "종료 시간은 시작 시간보다 빠를 수 없습니다."

            else -> null
        }

        if (problem != null || startDate == null || category == null) {
            return@with toast(
                problem ?: "시작일을 선택하세요."
            )
        }

        if (eventId != 0L && existing == null) return@with toast("일정을 찾을 수 없습니다.")

        val base = existing ?: ScheduleEvent(
            title = title,
            reminders = emptyList()
        )

        val place = editPlace.text.toString().trim()
        val link = editUrl.text.toString().trim()
        val memo = editMemo.text.toString().trim()

        val event = base.copy(
            title = title,
            activityId = activityId.takeIf { it != 0L },
            startAt = startDate.atTime(
                startTime ?: LocalTime.MIDNIGHT
            ),
            timeSpecified = startTime != null,
            endAt = endDate?.atTime(
                endTime ?: LocalTime.MIDNIGHT
            ),
            endTimeSpecified =
                endDate != null && endTime != null,
            place = if (place.isEmpty()) null else place,
            link = if (link.isEmpty()) null else link,
            memo = if (memo.isEmpty()) null else memo,
            category = category
        )
        btnSave.isEnabled = false
        val reopens = activity?.status == ActivityStatus.COMPLETED && event.completedAt == null

        lifecycleScope.launch {
            val error = viewModel.runWrite {
                saveEvent(event)
            }
            if (error == null) {
                val done = if (eventId == 0L) "등록되었습니다." else "수정되었습니다."
                toast(if (reopens) "$done 활동은 진행 중으로 바꿨어요." else done)
                finish()
            } else {
                btnSave.isEnabled = true
                toast(error)
            }
        }
    }

    private fun parseTime(text: String): LocalTime? =
        runCatching {
            LocalTime.parse(text, TIME_FORMAT)
        }.getOrNull()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
