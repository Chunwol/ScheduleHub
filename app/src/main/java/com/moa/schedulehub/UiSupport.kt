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
import android.graphics.Rect
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.moa.schedulehub.core.data.createWorkspaceRepository
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.feature.schedule.ScheduleEntryPoint
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.Deferred
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd")
val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** 모든 화면이 같은 방식으로 WorkspaceViewModel 을 만든다 */
class WorkspaceFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        WorkspaceViewModel(createWorkspaceRepository(app), (app as ScheduleEntryPoint).eventRepository) as T
}

/**
 * 저장·삭제를 요청하고 끝날 때까지 기다린다. 성공하면 null, 실패하면 오류 문구를 돌려준다.
 * 화면을 바로 닫으면 ViewModel 이 정리되면서 저장이 취소될 수 있어서 끝난 뒤에 닫는다.
 */
suspend fun WorkspaceViewModel.runWrite(action: WorkspaceViewModel.() -> Deferred<String?>): String? =
    action().await()

/** 보여 줄 대상이 지워졌으면 알려 주고 화면을 닫는다 */
fun Activity.closeAsMissing(message: String) {
    if (isFinishing) return
    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    finish()
}

fun ScheduleEvent.dateText(): String = startAt?.format(DATE_FORMAT).orEmpty()

/** "2026.11.07 14:00" 또는 시각을 모르면 "2026.11.07" */
fun LocalDateTime.withOptionalTime(timeSpecified: Boolean): String =
    format(DATE_FORMAT) + if (timeSpecified) " " + format(TIME_FORMAT) else ""

/** Moa 화면 문구: 0 → "당일", 60 → "1시간 전", 4320 → "3일 전" */
fun reminderLabel(minutes: Int): String = when (minutes) {
    0 -> "당일"
    4320 -> "3일 전"
    else -> com.moa.schedulehub.core.model.ReminderOptions.label(minutes)
}

fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text, DATE_FORMAT) }.getOrNull()

fun parseTime(text: String): LocalTime? = runCatching { LocalTime.parse(text, TIME_FORMAT) }.getOrNull()

/** 달력 점과 카드 막대 색 (Figma 분류 색) */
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

/** "9.26 (토) 14:00 ~ 17:00", 여러 날이면 "9.25 (금) ~ 9.26 (토)" */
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

/**
 * 상태바·하단 제스처 바에 화면 내용이 겹치지 않게, 화면 전체에 그만큼 여백을 준다.
 * 키보드가 올라오면 그 높이만큼 아래 여백을 늘려 입력칸과 저장 버튼이 가려지지 않게 한다.
 */
fun Activity.padForSystemBars() {
    val content = findViewById<View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
        v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
        insets
    }
}

/** 키보드를 내리고 입력칸의 커서도 푼다 */
fun View.hideKeyboard() {
    clearFocus()
    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
        .hideSoftInputFromWindow(windowToken, 0)
}

/**
 * 입력칸 바깥을 누르면 키보드를 내린다. 입력칸이 있는 모든 화면이 같게 움직이도록 각 Activity 의
 * dispatchTouchEvent 에서 부른다. 다른 입력칸을 누른 경우는 그 칸이 포커스를 이어받으니 내리지 않는다
 * (키보드가 내려갔다 올라오며 깜박이지 않게).
 */
fun Activity.hideKeyboardOnOutsideTouch(ev: MotionEvent) {
    if (ev.action != MotionEvent.ACTION_DOWN) return
    val focus = currentFocus as? EditText ?: return
    val x = ev.rawX.toInt()
    val y = ev.rawY.toInt()
    if (focus.containsPoint(x, y) || window.decorView.hasEditTextAt(x, y)) return
    focus.hideKeyboard()
}

private fun View.containsPoint(x: Int, y: Int): Boolean {
    val rect = Rect()
    return getGlobalVisibleRect(rect) && rect.contains(x, y)
}

private fun View.hasEditTextAt(x: Int, y: Int): Boolean {
    if (visibility != View.VISIBLE) return false
    if (this is EditText) return containsPoint(x, y)
    if (this !is ViewGroup) return false
    for (i in 0 until childCount) if (getChildAt(i).hasEditTextAt(x, y)) return true
    return false
}

/** 키보드의 검색·완료·엔터를 누르면 키보드를 내린다 */
fun EditText.hideKeyboardOnSearch() {
    setOnEditorActionListener { v, actionId, event ->
        val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
        if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || enter) {
            v.hideKeyboard()
            true
        } else {
            false
        }
    }
}

/** 검색창처럼 열자마자 입력하는 칸에 커서를 두고 키보드를 올린다 */
fun View.focusAndShowKeyboard() {
    requestFocus()
    post {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        manager.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }
}

/**
 * 입력하다 만 내용이 있으면 나가기 전에 한 번 묻는다. 뒤로 가기 키와 화면의 ‹ 버튼에 같이 적용한다.
 */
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

/** 일정 상태 배지: 상태 이름과 글자색·배경색을 한 곳의 규칙으로 정한다 */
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
