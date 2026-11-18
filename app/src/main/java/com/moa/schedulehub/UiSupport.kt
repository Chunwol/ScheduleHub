package com.moa.schedulehub

import android.app.Activity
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

/** 활동 상세·가져오기 화면에 활동을 넘길 때 쓰는 인텐트 값 */
const val EXTRA_ACTIVITY_ID = "activity_id"

/** 자료 보기 화면에 자료를 넘길 때 쓰는 인텐트 값 */
const val EXTRA_SOURCE_ID = "source_id"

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
suspend fun WorkspaceViewModel.runWrite(action: WorkspaceViewModel.() -> Unit): String? {
    clearError()
    action()
    return state.first { !it.saving }.error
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
        Category.CONTEST -> "#FFE08A"
        Category.COMPETITION -> "#FFC4A0"
        Category.EMPLOYMENT -> "#8FE3C8"
        Category.SCHOOL -> "#9CBFDD"
        Category.CLUB -> "#BDB0F0"
        Category.ETC -> "#D5D5D5"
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

/** 상태바·하단 제스처 바에 화면 내용이 겹치지 않게, 화면 전체에 그만큼 여백을 준다 */
fun Activity.padForSystemBars() {
    val content = findViewById<View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
}
