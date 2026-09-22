package com.moa.schedulehub.core.model

import com.moa.schedulehub.core.model.ScheduleEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 날짜·시간 표기를 한곳에 모았다.
 *
 * 로케일을 안 주면 기기 언어를 따라가서 요일이 (Thu) 로 찍힌다. 에뮬레이터에서 실제로 그랬다.
 * 시간 유무는 저장된 표식을 따른다. 00:00도 실제 지정한 시각일 수 있다.
 */
object EventFormats {

    private val ko = Locale.KOREAN
    private val dayShort = DateTimeFormatter.ofPattern("M월 d일 (E)", ko)
    private val dayLong = DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E)", ko)
    private val time = DateTimeFormatter.ofPattern("a h:mm", ko)
    private val month = DateTimeFormatter.ofPattern("yyyy년 M월", ko)
    private val dayHeader = DateTimeFormatter.ofPattern("M월 d일 EEEE", ko)

    /** 목록 카드: "10월 15일 (목) 오후 2:00" */
    fun short(at: LocalDateTime, timeSpecified: Boolean = at.toLocalTime() != LocalTime.MIDNIGHT): String =
        if (!timeSpecified) at.format(dayShort)
        else "${at.format(dayShort)} ${at.format(time)}"

    /** 상세 화면: "2026년 10월 15일 (목) 오후 2:00 ~ 10월 20일 (화)" */
    fun long(event: ScheduleEvent): String? {
        val start = event.startAt ?: return null
        val head = if (!event.timeSpecified) start.format(dayLong)
        else "${start.format(dayLong)} ${start.format(time)}"
        val end = event.endAt ?: return head
        if (end == start || (!event.timeSpecified && end.toLocalDate() == start.toLocalDate())) return head
        return if (end.toLocalDate() == start.toLocalDate()) "$head ~ ${end.format(time)}"
        else "$head ~ ${short(end, event.timeSpecified)}"
    }

    /** 달력 위쪽: "2026년 9월" */
    fun month(date: LocalDate): String = date.format(month)

    /** 달력 아래 목록 제목: "9월 15일 월요일" */
    fun dayHeader(date: LocalDate): String = date.format(dayHeader)

    /** 시간만: "오후 2:00". 시간을 모르면 null */
    fun timeOrNull(
        at: LocalDateTime?,
        timeSpecified: Boolean = at?.toLocalTime()?.let { it != LocalTime.MIDNIGHT } ?: false,
    ): String? = at?.takeIf { timeSpecified }?.format(time)
}
