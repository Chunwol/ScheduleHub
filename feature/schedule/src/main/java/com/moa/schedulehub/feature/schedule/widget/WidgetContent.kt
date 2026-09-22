package com.moa.schedulehub.feature.schedule.widget

import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.Dday
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.EventStatus
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 위젯 "다가오는 일정" 에 실을 내용.
 *
 * RemoteViews 는 JVM 테스트로 확인하기가 마땅치 않다. 그래서 무엇을 어떤 순서로 몇 개 보여 줄지는
 * 여기서 모두 정하고, 새 위젯 UI는 받은 대로 칸에 채우면 된다.
 * 날짜 문구는 만들지 않고 [Item.startAt] 만 넘긴다. 표기는 그리는 쪽이 정할 일이라서다.
 */
data class WidgetContent(
    val items: List<Item>,
    /** 칸이 모자라 싣지 못한 다가오는 일정 수. "외 N건" 에 쓴다 */
    val overflowCount: Int,
) {

    data class Item(
        /** 줄을 눌렀을 때 열 일정 */
        val id: Long,
        val title: String,
        val startAt: LocalDateTime,
        val dday: Dday,
        val category: Category,
        val subtitle: String? = null,
        val color: String? = null,
        val timeSpecified: Boolean = startAt.toLocalTime() != java.time.LocalTime.MIDNIGHT,
    )

    /**
     * 다가오는 일정이 아예 없다.
     * 칸 수가 0 이라 못 실은 경우까지 "일정 없음" 으로 보이면 안 되므로 [overflowCount] 도 같이 본다.
     */
    val isEmpty: Boolean get() = items.isEmpty() && overflowCount == 0

    companion object {

        /** 기본 크기 위젯에 들어가는 줄 수. 레이아웃에 만들어 둔 줄 수와 같다 */
        const val DEFAULT_LIMIT = 3

        /**
         * 같은 시각이면 제목, 제목까지 같으면 먼저 저장한 일정(id) 순.
         * 끝까지 순서를 정해 두지 않으면 DB 가 돌려주는 순서에 따라 갱신할 때마다 줄이 뒤바뀐다.
         */
        private val order = compareBy<Item> { it.startAt }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            .thenBy { it.id }

        /**
         * @param today 기기 날짜. 테스트에서 고정할 수 있게 밖에서 받는다
         * @param limit 실을 줄 수. 0 이하면 하나도 싣지 않고 전부 [overflowCount] 로 센다
         *
         * 오늘 일정은 시각이 지났어도 남긴다. 목록 화면의 "다가오는 일정" 과 같은 규칙이다.
         * 여러 날에 걸친 일정도 시작일로만 판단한다. 위젯만 기준이 다르면 목록에 없는 일정이 위젯에 뜬다.
         * 지났는지는 [Dday.urgency] 로 본다. 목록·상세와 한 규칙을 따라야 색과 표시가 어긋나지 않는다.
         */
        fun build(
            events: List<ScheduleEvent>,
            today: LocalDate,
            limit: Int = DEFAULT_LIMIT,
        ): WidgetContent {
            val upcoming = events
                .filter { it.needsReminder }
                .mapNotNull { event ->
                    // 날짜 미정 일정은 남은 날수를 셀 수 없어 위젯에 올리지 않는다
                    val start = event.startAt ?: return@mapNotNull null
                    Item(
                        id = event.id,
                        title = event.activityTitle ?: event.title,
                        startAt = start,
                        dday = Dday.between(today, start.toLocalDate()),
                        category = event.category,
                        subtitle = event.activityTitle?.let { event.title },
                        color = event.activityColor,
                        timeSpecified = event.timeSpecified,
                    )
                }
                .filter { it.dday.urgency != Dday.Urgency.PAST }
                .sortedWith(order)

            val shown = upcoming.take(limit.coerceAtLeast(0))
            return WidgetContent(items = shown, overflowCount = upcoming.size - shown.size)
        }
    }
}
