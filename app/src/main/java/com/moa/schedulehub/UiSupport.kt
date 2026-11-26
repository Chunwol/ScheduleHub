package com.moa.schedulehub

import android.app.Activity
import android.content.res.ColorStateList
import android.widget.TextView
import com.moa.schedulehub.core.model.EventPhase
import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Color
import com.moa.schedulehub.core.model.Category
import java.time.LocalTime
import java.util.Locale
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.moa.schedulehub.core.data.createWorkspaceRepository
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.feature.schedule.ScheduleEntryPoint
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd")
val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

class WorkspaceFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        WorkspaceViewModel(createWorkspaceRepository(app), (app as ScheduleEntryPoint).eventRepository) as T
}

suspend fun WorkspaceViewModel.runWrite(action: WorkspaceViewModel.() -> Unit): String? {
    clearError()
    action()
    return state.first { !it.saving }.error
}

fun ScheduleEvent.dateText(): String = startAt?.format(DATE_FORMAT).orEmpty()

fun LocalDateTime.withOptionalTime(timeSpecified: Boolean): String =
    format(DATE_FORMAT) + if (timeSpecified) " " + format(TIME_FORMAT) else ""

fun reminderLabel(minutes: Int): String = when (minutes) {
    0 -> "당일"
    4320 -> "3일 전"
    else -> com.moa.schedulehub.core.model.ReminderOptions.label(minutes)
}

fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text, DATE_FORMAT) }.getOrNull()

fun parseTime(text: String): LocalTime? = runCatching { LocalTime.parse(text, TIME_FORMAT) }.getOrNull()

fun Category.pastel(): Int = Color.parseColor(
    when (this) {
        Category.CONTEST -> "#FBEAA4"
        Category.COMPETITION -> "#FBC5A4"
        Category.EMPLOYMENT -> "#95E7CC"
        Category.SCHOOL -> "#99BFDB"
        Category.CLUB -> "#B7A4FB"
        Category.ETC -> "#DCDCDC"
    }
)

fun ScheduleEvent.rangeText(): String {
    val start = startAt ?: return ""
    val day = DateTimeFormatter.ofPattern("M.d (E)", Locale.KOREA)
    val startText = start.format(day) + if (timeSpecified) " " + start.format(TIME_FORMAT) else ""
    val end = endAt ?: return startText
    return if (end.toLocalDate() == start.toLocalDate()) {
        if (endTimeSpecified) "$startText ~ ${end.format(TIME_FORMAT)}" else startText
    } else {
        "$startText ~ " + end.format(day) + if (endTimeSpecified) " " + end.format(TIME_FORMAT) else ""
    }
}

fun Context.pickDate(initial: LocalDate?, onPicked: (LocalDate) -> Unit) {
    val base = initial ?: LocalDate.now()
    DatePickerDialog(this, { _, year, month, day -> onPicked(LocalDate.of(year, month + 1, day)) },
        base.year, base.monthValue - 1, base.dayOfMonth).show()
}

fun Context.pickTime(initial: LocalTime?, onPicked: (LocalTime) -> Unit) {
    val base = initial ?: LocalTime.of(14, 0)
    TimePickerDialog(this, { _, hour, minute -> onPicked(LocalTime.of(hour, minute)) },
        base.hour, base.minute, true).show()
}

fun Activity.padForSystemBars() {
    val content = findViewById<View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
        v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
        insets
    }
}

fun View.focusAndShowKeyboard() {
    requestFocus()
    post {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        manager.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }
}

fun androidx.appcompat.app.AppCompatActivity.guardLeave(backButton: View, hasChanges: () -> Boolean) {
    val back = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (!hasChanges()) return finish()
            androidx.appcompat.app.AlertDialog.Builder(this@guardLeave)
                .setTitle("나갈까요?")
                .setMessage("입력한 내용이 저장되지 않고 사라져요.")
                .setNegativeButton("계속 작성", null)
                .setPositiveButton("나가기") { _, _ -> finish() }
                .create()
                .showRounded()
        }
    }
    onBackPressedDispatcher.addCallback(this, back)
    backButton.setOnClickListener { back.handleOnBackPressed() }
}

fun TextView.showPhase(phase: EventPhase) {
    val (text, bg) = when (phase) {
        EventPhase.UPCOMING -> R.color.state_upcoming to R.color.state_upcoming_bg
        EventPhase.ONGOING -> R.color.state_ongoing to R.color.state_ongoing_bg
        EventPhase.ENDED -> R.color.state_ended to R.color.state_ended_bg
        EventPhase.DONE -> R.color.state_completed to R.color.state_completed_bg
    }
    this.text = phase.label
    setTextColor(context.getColor(text))
    backgroundTintList = ColorStateList.valueOf(context.getColor(bg))
}
