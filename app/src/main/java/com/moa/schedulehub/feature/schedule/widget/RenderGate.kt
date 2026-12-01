package com.moa.schedulehub.feature.schedule.widget

/**
 * 겹친 위젯 갱신 가운데 늦게 끝난 옛 요청이 새 화면을 덮어쓰지 못하게 한다.
 *
 * 일정을 연달아 저장하면 갱신 요청이 여러 번 들어오고 요청마다 DB 를 따로 읽는다.
 * 읽기가 끝나는 순서는 보장되지 않아서, 먼저 시작한 요청이 나중에 그리면
 * 방금 저장한 일정이 위젯에서 사라진 것처럼 보인다.
 * 브로드캐스트가 한 번에 하나씩 온다는 시스템 동작에 기대지 않고 여기서 순서를 정한다.
 *
 * 가장 나중에 시작한 요청은 반드시 그린다. 마지막 변경 뒤에 읽었으니 그 내용이 최신이다.
 */
class RenderGate {

    private var started = 0L
    private var applied = 0L

    /** 요청을 시작할 때 받는 번호. 나중에 시작할수록 크다 */
    @Synchronized
    fun begin(): Long = ++started

    /**
     * 더 나중에 시작한 요청이 아직 그리지 않았을 때만 [render] 를 실행한다.
     *
     * [render] 가 예외를 던지면 그린 것으로 치지 않는다. 그래야 옛 요청이라도 대신 그릴 수 있다.
     * @return 그렸으면 true
     */
    @Synchronized
    fun applyIfLatest(ticket: Long, render: () -> Unit): Boolean {
        if (ticket < applied) return false
        render()
        applied = ticket
        return true
    }
}
