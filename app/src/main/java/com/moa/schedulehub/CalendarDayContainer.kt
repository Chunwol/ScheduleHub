package com.moa.schedulehub

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.ViewContainer
import com.moa.schedulehub.databinding.CalendarMainBinding
import java.time.DayOfWeek
import java.time.LocalDate

class CalendarDayContainer(
    private val binding: CalendarMainBinding
) : ViewContainer(binding.root) {
    fun bind(data: CalendarDay, selectDay: LocalDate, dotColors: List<Int> = emptyList(), smallCalendar: Boolean = false) {

        binding.root.layoutParams.height = ((if (smallCalendar) 45 else 68) * binding.root.resources.displayMetrics.density).toInt()
        val size = ((if (smallCalendar) 28 else 34) * binding.root.resources.displayMetrics.density).toInt()
        binding.oneDay.layoutParams.width = size
        binding.oneDay.layoutParams.height = size
        binding.dayPlan.layoutParams.height = ((if (smallCalendar) 13 else 16) * binding.root.resources.displayMetrics.density).toInt()

        binding.oneDay.text = data.date.dayOfMonth.toString()

        val color = when {

            (data.position == DayPosition.MonthDate) && (data.date.dayOfWeek == DayOfWeek.SUNDAY)
                 -> Color.rgb(177, 55, 55)
            (data.position == DayPosition.MonthDate) && (data.date.dayOfWeek == DayOfWeek.SATURDAY)
                -> Color.rgb(0, 136, 255)
            data.position == DayPosition.MonthDate -> Color.BLACK
            else -> Color.argb(100, 128, 128, 128)
        }
        binding.oneDay.setTextColor(color)

        if (data.position == DayPosition.MonthDate && data.date == selectDay) {
            binding.oneDay.setBackgroundResource(R.drawable.select_day)
            binding.oneDay.setTextColor(Color.WHITE)
        }
        else {
            binding.oneDay.background = null
            binding.oneDay.setTextColor(color)
        }

        binding.dayPlan.removeAllViews()
        binding.textPlanCount.visibility = View.GONE
        if (data.position == DayPosition.MonthDate) {
            val size = (6 * binding.root.resources.displayMetrics.density).toInt()
            dotColors.take(3).forEach { c ->
                binding.dayPlan.addView(View(binding.root.context).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
                }, LinearLayout.LayoutParams(size, size).apply { setMargins(size / 3, size / 2, size / 3, 0) })
            }
            val remainderCount = dotColors.size - 3

            binding.textPlanCount.text = "+${remainderCount}"
            binding.textPlanCount.visibility =
                if (remainderCount > 0 && !smallCalendar) View.VISIBLE else View.GONE
        }
    }
}
