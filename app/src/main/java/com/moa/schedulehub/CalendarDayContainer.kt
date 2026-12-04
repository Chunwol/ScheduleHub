package com.moa.schedulehub

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.ViewContainer
import com.moa.schedulehub.databinding.CalendarMainBinding
import java.time.DayOfWeek
import java.time.LocalDate

class CalendarDayContainer(
    private val binding: CalendarMainBinding
) : ViewContainer(binding.root) {
    private val titleLayer = LinearLayout(binding.root.context).apply { orientation = LinearLayout.VERTICAL }
    private val markerLayer = LinearLayout(binding.root.context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_HORIZONTAL
    }

    init {
        titleLayer.setPadding(0, (5 * binding.root.resources.displayMetrics.density).toInt(), 0, 0)
        binding.dayPlan.addView(titleLayer, FrameLayout.LayoutParams(-1, -2))
        binding.dayPlan.addView(markerLayer, FrameLayout.LayoutParams(-1, -2))
    }

    internal fun updatePresentation(rowHeightPx: Int, expansion: Float, dayWidthPx: Int = 0) {
        if (binding.root.layoutParams.height != rowHeightPx ||
            (dayWidthPx > 0 && binding.root.layoutParams.width != dayWidthPx)) {
            binding.root.layoutParams = binding.root.layoutParams.apply {
                height = rowHeightPx
                if (dayWidthPx > 0) width = dayWidthPx
            }
        }
        titleLayer.alpha = expansion
        markerLayer.alpha = 1f - expansion
    }

    internal fun bind(
        data: CalendarDay,
        selectDay: LocalDate,
        eventColors: List<Int> = emptyList(),
        titles: CalendarCellTitles = CalendarCellTitles(emptyList(), 0),
        rowHeightPx: Int? = null,
        titleAlpha: Float = 1f,
    ) {
        val density = binding.root.resources.displayMetrics.density
        binding.root.layoutParams.height = rowHeightPx ?: (58 * density).toInt()
        val daySize = (24 * density).toInt()
        binding.oneDay.layoutParams.width = daySize
        binding.oneDay.layoutParams.height = daySize
        binding.oneDay.gravity = android.view.Gravity.CENTER
        binding.oneDay.setPadding(0, 0, 0, 0)
        binding.oneDay.text = data.date.dayOfMonth.toString()

        val dateColor = when {
            data.position != DayPosition.MonthDate -> Color.argb(100, 128, 128, 128)
            data.date.dayOfWeek == DayOfWeek.SUNDAY -> Color.rgb(177, 55, 55)
            data.date.dayOfWeek == DayOfWeek.SATURDAY -> Color.rgb(0, 136, 255)
            else -> Color.BLACK
        }
        val isToday = data.position == DayPosition.MonthDate && data.date == LocalDate.now()
        when (calendarDateStyle(isToday, data.position == DayPosition.MonthDate && data.date == selectDay)) {
            CalendarDateStyle.TODAY -> {
                binding.oneDay.background = dayCircle(Color.rgb(211, 48, 48))
                binding.oneDay.setTextColor(Color.WHITE)
            }
            CalendarDateStyle.SELECTED -> {
                binding.oneDay.background = dayCircle(Color.rgb(250, 220, 220))
                binding.oneDay.setTextColor(dateColor)
            }
            CalendarDateStyle.NORMAL -> {
                binding.oneDay.background = null
                binding.oneDay.setTextColor(dateColor)
            }
        }

        titleLayer.removeAllViews()
        markerLayer.removeAllViews()
        updatePresentation(rowHeightPx ?: (58 * density).toInt(), titleAlpha)
        if (data.position == DayPosition.MonthDate) {
                titles.visibleTitles.forEachIndexed { index, title ->
                    val color = eventColors.getOrNull(index) ?: Color.LTGRAY
                    titleLayer.addView(
                        TextView(binding.root.context).apply {
                            text = title
                            textSize = 11f
                            setTextColor(Color.rgb(45, 45, 45))
                            includeFontPadding = false
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            maxLines = 1
                            ellipsize = null
                            setPadding((5 * density).toInt(), 0, (5 * density).toInt(), 0)
                            background = GradientDrawable().apply {
                                cornerRadius = 2 * density
                                setColor(color)
                            }
                        },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (20 * density).toInt(),
                        ).apply {
                            setMargins((1 * density).toInt(), (1 * density).toInt(), (1 * density).toInt(), 0)
                        },
                    )
                }
                if (titles.overflowCount > 0) {
                    titleLayer.addView(
                        TextView(binding.root.context).apply {
                            text = "+${titles.overflowCount}"
                            textSize = 9f
                            setTextColor(Color.DKGRAY)
                            includeFontPadding = false
                            maxLines = 1
                        },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (15 * density).toInt(),
                        ).apply { setMargins((2 * density).toInt(), (1 * density).toInt(), 0, 0) },
                    )
                }
            if (eventColors.isNotEmpty()) {
                eventColors.take(3).forEach { color ->
                    val size = (6 * density).toInt()
                    markerLayer.addView(
                        View(binding.root.context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(color)
                            }
                        },
                        LinearLayout.LayoutParams(size, size).apply {
                            setMargins((1 * density).toInt(), (4 * density).toInt(), (1 * density).toInt(), 0)
                        },
                    )
                }
            }
        }
    }

    private fun dayCircle(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }
}
