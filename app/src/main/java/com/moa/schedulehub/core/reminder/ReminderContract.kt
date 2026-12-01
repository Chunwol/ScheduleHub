package com.moa.schedulehub.core.reminder

/**
 * 알림이나 위젯을 눌렀을 때 일정 상세 화면을 여는 약속.
 *
 * 알림 모듈이 상세 화면 클래스를 직접 알면 모듈이 서로 얽힌다.
 * 그래서 액션 이름만 정해 두고, 상세 화면이 이 액션을 받겠다고 매니페스트에 적는다.
 */
object ReminderContract {
    const val ACTION_OPEN_EVENT = "com.moa.schedulehub.action.OPEN_EVENT"
    const val EXTRA_EVENT_ID = "event_id"

    /** 일정 알림 채널. 알림 설정 화면이 채널이 꺼졌는지 확인한다 */
    const val CHANNEL_ID = "event_reminder"
}
