package com.moa.schedulehub.feature.schedule.widget

import java.time.ZonedDateTime

/** 새 위젯에서 날짜가 바뀌는 시점을 계산할 때 사용한다. 실제 예약과 그리기는 UI에서 연결한다. */
object MidnightRefresh {
    const val WINDOW_MILLIS: Long = 10 * 60 * 1000L
    fun nextAt(now: ZonedDateTime): ZonedDateTime = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
}
