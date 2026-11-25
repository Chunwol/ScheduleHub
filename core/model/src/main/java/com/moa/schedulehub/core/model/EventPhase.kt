package com.moa.schedulehub.core.model

import java.time.LocalDateTime

/**
 * 화면에 보여 주는 일정의 진행 상태.
 *
 * DB 에는 사용자가 누른 완료 시각([ScheduleEvent.completedAt])만 있다. 나머지는 시간이 지나면
 * 저절로 바뀌는 값이라 저장하지 않고 볼 때마다 계산한다.
 */
enum class EventPhase(val label: String) {
    UPCOMING("예정"),
    ONGOING("진행 중"),
    /** 기간이 지났는데 사용자가 완료 표시를 하지 않은 일정 */
    ENDED("종료"),
    /** 사용자가 완료를 누른 일정 */
    DONE("완료");

    /** 더 이상 앞으로 할 일이 아닌 상태(종료·완료) */
    val isFinished: Boolean get() = this == ENDED || this == DONE
}

/**
 * 위에서부터 먼저 맞는 것 하나로 정한다. 그래서 네 상태가 겹치지 않고 합이 전체와 맞는다.
 *
 * - 완료: 사용자가 완료로 표시했다 (시간과 상관없이 가장 먼저 본다)
 * - 종료: 완료 표시 없이 기간이 지났다
 * - 진행 중: 시작했고 아직 안 끝났다
 * - 예정: 아직 시작 전이다 (마감까지 남은 날은 [Dday] 로 따로 보여 준다)
 *
 * 끝난 시점은 종료 시각을 적었으면 그 시각, 날짜만 있으면 그날이 다 지났을 때다.
 * 종료가 없으면 시작한 날이 다 지났을 때로 본다.
 */
fun ScheduleEvent.phase(now: LocalDateTime = LocalDateTime.now()): EventPhase {
    if (completedAt != null) return EventPhase.DONE
    // 날짜를 아직 못 정한 초안. 저장된 일정에는 없다
    val start = startAt ?: return EventPhase.UPCOMING

    val today = now.toLocalDate()
    val end = endAt
    val ended = if (end != null && endTimeSpecified) !now.isBefore(end)
    else today.isAfter((end ?: start).toLocalDate())
    if (ended) return EventPhase.ENDED

    val started = if (timeSpecified) {
        !now.isBefore(start)
    } else {
        // 날짜만 아는 일정은 시작 시각이 없다. 여러 날에 걸치면 첫날부터 진행 중으로 보고,
        // 마감일처럼 하루짜리면 그날 하루는 예정으로 남긴다
        val spansDays = end != null && end.toLocalDate().isAfter(start.toLocalDate())
        spansDays && !today.isBefore(start.toLocalDate())
    }
    return if (started) EventPhase.ONGOING else EventPhase.UPCOMING
}

/**
 * 일정 목록 위쪽 탭.
 *
 * 미완료는 완료가 아닌 모든 일정(예정·진행 중·종료)이다. 종료는 미완료에서만 보이고,
 * 완료 탭에는 사용자가 완료를 누른 일정만 들어간다.
 */
enum class EventFilter(val label: String) {
    OPEN("미완료"),
    UPCOMING("예정"),
    ONGOING("진행 중"),
    ENDED("종료"),
    DONE("완료");

    fun matches(phase: EventPhase): Boolean = when (this) {
        OPEN -> phase != EventPhase.DONE
        UPCOMING -> phase == EventPhase.UPCOMING
        ONGOING -> phase == EventPhase.ONGOING
        ENDED -> phase == EventPhase.ENDED
        DONE -> phase == EventPhase.DONE
    }
}
