package com.moa.schedulehub.widget

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.moa.schedulehub.R
import com.moa.schedulehub.core.model.MonthGrid
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.pastel
import java.time.LocalDate
import java.time.YearMonth

/** 홈 화면 위젯 "이번 달" (4x4). 일정이 있는 날에 점을 찍고 오늘은 동그라미로 표시한다 */
class MonthWidgetProvider : EventWidgetProvider() {

    override fun views(context: Context, events: List<ScheduleEvent>, today: LocalDate): RemoteViews {
        val month = YearMonth.from(today)
        val views = RemoteViews(context.packageName, R.layout.widget_month)
        views.setOnClickPendingIntent(R.id.widgetRoot, openApp(context))
        views.setTextViewText(R.id.monthTitle, "${month.year}년 ${month.monthValue}월")

        // 앱 달력과 같은 규칙(보이는 일정만, 여러 날 일정은 걸친 날마다)으로 날짜별로 묶는다
        val byDate = MonthGrid.groupByDate(events.filter { it.isVisible })
        MonthGrid.of(month).forEachIndexed { i, cell ->
            val isToday = cell.date == today
            views.setTextViewText(dayIds[i], cell.date.dayOfMonth.toString())
            views.setTextColor(
                dayIds[i],
                when {
                    isToday -> Color.WHITE
                    !cell.inMonth -> Color.parseColor("#C8C8C8")
                    else -> Color.parseColor("#161616")
                },
            )
            views.setInt(dayIds[i], "setBackgroundResource", if (isToday) R.drawable.bg_widget_today else 0)

            val first = byDate[cell.date]?.firstOrNull()
            views.setViewVisibility(dotIds[i], if (first != null && cell.inMonth) View.VISIBLE else View.INVISIBLE)
            if (first != null) views.setTextColor(dotIds[i], first.category.pastel())
        }
        return views
    }

    private companion object {
        /** 42칸(6주 x 7일)의 날짜 글자와 점. 레이아웃의 d0..d41, e0..e41 과 같은 순서다 */
        val dayIds = intArrayOf(
            R.id.d0, R.id.d1, R.id.d2, R.id.d3, R.id.d4, R.id.d5, R.id.d6,
            R.id.d7, R.id.d8, R.id.d9, R.id.d10, R.id.d11, R.id.d12, R.id.d13,
            R.id.d14, R.id.d15, R.id.d16, R.id.d17, R.id.d18, R.id.d19, R.id.d20,
            R.id.d21, R.id.d22, R.id.d23, R.id.d24, R.id.d25, R.id.d26, R.id.d27,
            R.id.d28, R.id.d29, R.id.d30, R.id.d31, R.id.d32, R.id.d33, R.id.d34,
            R.id.d35, R.id.d36, R.id.d37, R.id.d38, R.id.d39, R.id.d40, R.id.d41,
        )
        val dotIds = intArrayOf(
            R.id.e0, R.id.e1, R.id.e2, R.id.e3, R.id.e4, R.id.e5, R.id.e6,
            R.id.e7, R.id.e8, R.id.e9, R.id.e10, R.id.e11, R.id.e12, R.id.e13,
            R.id.e14, R.id.e15, R.id.e16, R.id.e17, R.id.e18, R.id.e19, R.id.e20,
            R.id.e21, R.id.e22, R.id.e23, R.id.e24, R.id.e25, R.id.e26, R.id.e27,
            R.id.e28, R.id.e29, R.id.e30, R.id.e31, R.id.e32, R.id.e33, R.id.e34,
            R.id.e35, R.id.e36, R.id.e37, R.id.e38, R.id.e39, R.id.e40, R.id.e41,
        )
    }
}
