package com.moa.schedulehub.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.moa.schedulehub.R
import com.moa.schedulehub.core.model.MonthGrid
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.pastel
import java.time.LocalDate
import java.time.YearMonth

/**
 * 홈 화면 위젯 "달력" (4x4).
 *
 * 일정이 있는 날에 점을 찍고, 날짜를 누르면 그날을 골라 아래에 그날 일정을 보여 준다.
 * ‹ › 로 달을 넘기고, 제목을 누르면 오늘로 돌아온다. 고른 날과 넘긴 달은 위젯 안에서만 기억한다.
 */
class MonthWidgetProvider : EventWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        when (intent.action) {
            ACTION_PREV, ACTION_NEXT -> prefs.edit()
                .putInt(KEY_OFFSET, prefs.getInt(KEY_OFFSET, 0) + if (intent.action == ACTION_NEXT) 1 else -1)
                .remove(KEY_SELECTED).apply()
            ACTION_TODAY -> prefs.edit().clear().apply()
            ACTION_SELECT -> prefs.edit().putLong(KEY_SELECTED, intent.getLongExtra(EXTRA_DAY, 0L)).apply()
            else -> return super.onReceive(context, intent)
        }
        refresh(context)
    }

    override fun views(context: Context, events: List<ScheduleEvent>, today: LocalDate): RemoteViews {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val month = YearMonth.from(today).plusMonths(prefs.getInt(KEY_OFFSET, 0).toLong())
        // 고른 날이 없거나 보이는 달 밖이면 그 달의 오늘(없으면 1일)을 고른 것으로 친다
        val picked = prefs.getLong(KEY_SELECTED, -1L).takeIf { it >= 0 }?.let(LocalDate::ofEpochDay)
        val selected = picked?.takeIf { YearMonth.from(it) == month } ?: if (YearMonth.from(today) == month) today else month.atDay(1)

        val views = RemoteViews(context.packageName, R.layout.widget_month)
        views.setOnClickPendingIntent(R.id.widgetRoot, openApp(context))
        views.setTextViewText(R.id.monthTitle, "${month.year}년 ${month.monthValue}월")
        views.setOnClickPendingIntent(R.id.monthTitle, own(context, ACTION_TODAY, 3102))
        views.setOnClickPendingIntent(R.id.btnPrev, own(context, ACTION_PREV, 3100))
        views.setOnClickPendingIntent(R.id.btnNext, own(context, ACTION_NEXT, 3101))

        // 앱 달력과 같은 규칙(보이는 일정만, 여러 날 일정은 걸친 날마다)으로 날짜별로 묶는다
        val byDate = MonthGrid.groupByDate(events.filter { it.isVisible })
        MonthGrid.of(month).forEachIndexed { i, cell ->
            val isSelected = cell.date == selected
            views.setTextViewText(dayIds[i], cell.date.dayOfMonth.toString())
            views.setTextColor(
                dayIds[i],
                when {
                    isSelected -> Color.WHITE
                    cell.date == today -> Color.parseColor("#4F5FD6")
                    !cell.inMonth -> Color.parseColor("#C8C8C8")
                    else -> Color.parseColor("#161616")
                },
            )
            views.setInt(dayIds[i], "setBackgroundResource", if (isSelected) R.drawable.bg_widget_today else 0)

            val first = byDate[cell.date]?.firstOrNull()
            views.setViewVisibility(dotIds[i], if (first != null && cell.inMonth) View.VISIBLE else View.INVISIBLE)
            if (first != null) views.setTextColor(dotIds[i], first.category.pastel())

            views.setOnClickPendingIntent(
                cellIds[i],
                own(context, ACTION_SELECT, 3200 + i) { putExtra(EXTRA_DAY, cell.date.toEpochDay()) },
            )
        }

        val titles = byDate[selected].orEmpty().map { it.activityTitle ?: it.title }
        views.setTextViewText(
            R.id.selectedInfo,
            "${selected.monthValue}.${selected.dayOfMonth} " + if (titles.isEmpty()) "일정 없음" else titles.joinToString(" · "),
        )
        views.setOnClickPendingIntent(R.id.selectedInfo, openApp(context))
        return views
    }

    /** 이 위젯이 스스로 받는 클릭. 칸마다 요청 번호가 달라야 서로 덮어쓰지 않는다 */
    private fun own(context: Context, action: String, request: Int, extras: Intent.() -> Unit = {}): PendingIntent =
        PendingIntent.getBroadcast(
            context, request,
            Intent(context, MonthWidgetProvider::class.java).setAction(action).apply(extras),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val PREFS = "month_widget"
        const val KEY_OFFSET = "offset"
        const val KEY_SELECTED = "selected"
        const val EXTRA_DAY = "day"
        const val ACTION_PREV = "com.moa.schedulehub.widget.MONTH_PREV"
        const val ACTION_NEXT = "com.moa.schedulehub.widget.MONTH_NEXT"
        const val ACTION_TODAY = "com.moa.schedulehub.widget.MONTH_TODAY"
        const val ACTION_SELECT = "com.moa.schedulehub.widget.MONTH_SELECT"

        /** 42칸(6주 x 7일). 레이아웃의 c0..c41, d0..d41, e0..e41 과 같은 순서다 */
        val cellIds = intArrayOf(
            R.id.c0, R.id.c1, R.id.c2, R.id.c3, R.id.c4, R.id.c5, R.id.c6,
            R.id.c7, R.id.c8, R.id.c9, R.id.c10, R.id.c11, R.id.c12, R.id.c13,
            R.id.c14, R.id.c15, R.id.c16, R.id.c17, R.id.c18, R.id.c19, R.id.c20,
            R.id.c21, R.id.c22, R.id.c23, R.id.c24, R.id.c25, R.id.c26, R.id.c27,
            R.id.c28, R.id.c29, R.id.c30, R.id.c31, R.id.c32, R.id.c33, R.id.c34,
            R.id.c35, R.id.c36, R.id.c37, R.id.c38, R.id.c39, R.id.c40, R.id.c41,
        )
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
