package com.moa.schedulehub

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.MonthDayBinder
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.CalendarMainBinding
import com.moa.schedulehub.databinding.DatePickerBinding
import com.moa.schedulehub.databinding.FragmentCalendarBinding
import com.moa.schedulehub.databinding.ItemCalendarEventBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

class CalendarFragment : Fragment() {
    private var _binding: FragmentCalendarBinding? = null
    private val binding get() = _binding!!
    private val viewModel by lazy {
        ViewModelProvider(requireActivity(), WorkspaceFactory(requireActivity().application))[WorkspaceViewModel::class.java]
    }
    private lateinit var adapter: EventAdapter
    private var smallCalendar = false
    private var selectDay: LocalDate = LocalDate.now()
    private var eventsByDate: Map<LocalDate, List<ScheduleEvent>> = emptyMap()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = EventAdapter { event ->
            startActivity(
                Intent(requireContext(), ScheduleDetailActivity::class.java)
                    .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
            )
        }
        adapter.onLongClick = { event ->
            requireContext().showItemMenu(
                event.title, "이 일정이 삭제되며 되돌릴 수 없습니다.",
                onEdit = {
                    startActivity(
                        Intent(requireContext(), ScheduleEditActivity::class.java)
                            .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
                    )
                },
                onDelete = {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val error = viewModel.runWrite { deleteEvent(event.id) }
                        Toast.makeText(requireContext(), error ?: "삭제되었습니다.", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
        binding.yesSchedule.adapter = adapter
        binding.yesSchedule.layoutManager = LinearLayoutManager(requireContext())

        binding.calendarView.setup(YearMonth.of(1900, 1), YearMonth.of(2100, 12), DayOfWeek.SUNDAY)

        val calendarBinder = object : MonthDayBinder<CalendarDayContainer> {
            override fun create(view: View): CalendarDayContainer = CalendarDayContainer(CalendarMainBinding.bind(view))

            override fun bind(container: CalendarDayContainer, data: CalendarDay) {
                val colors = eventsByDate[data.date].orEmpty().map { it.category.pastel() }
                container.bind(data, selectDay, colors, smallCalendar)

                container.view.setOnClickListener {
                    if (data.position == DayPosition.MonthDate) viewModel.selectDate(data.date)
                }
            }
        }
        binding.calendarView.dayBinder = calendarBinder

        binding.calendarView.monthScrollListener = { month ->
            binding.YM.text = "${month.yearMonth.year}년 ${month.yearMonth.monthValue}월"
            if (YearMonth.from(selectDay) != month.yearMonth) {
                val today = LocalDate.now()
                viewModel.selectDate(if (YearMonth.from(today) == month.yearMonth) today else month.yearMonth.atDay(1))
            }
        }

        binding.beforeCalenderBtn.setOnClickListener { moveMonth(-1) }
        binding.afterCalenderBtn.setOnClickListener { moveMonth(1) }

        binding.YM.setOnClickListener {
            val dialogBinding = DatePickerBinding.inflate(layoutInflater)
            dialogBinding.datePicker.updateDate(selectDay.year, selectDay.monthValue - 1, selectDay.dayOfMonth)

            AlertDialog.Builder(requireContext())
                .setView(dialogBinding.root)
                .setNegativeButton("취소", null)
                .setPositiveButton("확인") { _, _ ->
                    viewModel.selectDate(
                        LocalDate.of(dialogBinding.datePicker.year, dialogBinding.datePicker.month + 1, dialogBinding.datePicker.dayOfMonth)
                    )
                }
                .create()
                .showRounded()
        }

        binding.btnToday.setOnClickListener { viewModel.selectDate(LocalDate.now()) }

        val swipe = android.view.GestureDetector(requireContext(), object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                val dy = e2.y - start.y

                if (kotlin.math.abs(dy) > kotlin.math.abs(dx) && kotlin.math.abs(dy) > 80 * resources.displayMetrics.density) {
                    if (dy < 0) { calendarSize(true) }
                    else if (!binding.yesSchedule.canScrollVertically(-1)) {
                        calendarSize(false)
                    }
                    return true
                }
                if (kotlin.math.abs(dx) < 80 * resources.displayMetrics.density || kotlin.math.abs(dx) < kotlin.math.abs(dy) * 1.5f) return false
                viewModel.selectDate(selectDay.plusDays(if (dx < 0) 1 else -1))
                return true

            }
        })
        binding.yesSchedule.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
                swipe.onTouchEvent(e)
                return false
            }
        })
        val emptySwipe = View.OnTouchListener { v, e -> swipe.onTouchEvent(e); if (e.action == android.view.MotionEvent.ACTION_UP) v.performClick(); true }
        binding.noSchedule.setOnTouchListener(emptySwipe)
        binding.selectedDate.setOnTouchListener(emptySwipe)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
    }

    private fun calendarSize(small: Boolean) {

        if (smallCalendar == small) return
        smallCalendar = small

        binding.calendarView.notifyCalendarChanged()
        binding.calendarView.requestLayout()
    }
    private fun moveMonth(offset: Long) {
        val shown = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        val target = shown.plusMonths(offset)
        val today = LocalDate.now()
        viewModel.selectDate(if (YearMonth.from(today) == target) today else target.atDay(1))
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun render(state: WorkspaceState) {
        selectDay = state.selectedDate
        eventsByDate = state.eventsByDate

        val month = YearMonth.from(selectDay)
        binding.YM.text = "${month.year}년 ${month.monthValue}월"
        if (binding.calendarView.findFirstVisibleMonth()?.yearMonth != month) binding.calendarView.scrollToMonth(month)
        binding.calendarView.notifyCalendarChanged()

        binding.btnToday.visibility = if (selectDay == LocalDate.now()) View.GONE else View.VISIBLE
        binding.selectedDate.text = selectDay.format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREA))
        val events = state.selectedEvents
        adapter.submit(events)
        binding.noSchedule.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE
        binding.yesSchedule.visibility = if (events.isEmpty()) View.GONE else View.VISIBLE

        binding.yesSchedule.setPadding(binding.yesSchedule.paddingLeft, binding.yesSchedule.paddingTop, binding.yesSchedule.paddingRight, 0)
        binding.yesSchedule.post {
            _binding?.yesSchedule?.let { rv ->
                if (rv.canScrollVertically(1) || rv.canScrollVertically(-1)) {
                    rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, (100 * resources.displayMetrics.density).toInt())
                }
            }
        }

        state.error?.let {
            Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    private class EventAdapter(private val onClick: (ScheduleEvent) -> Unit) : RecyclerView.Adapter<EventAdapter.Holder>() {
        var onLongClick: (ScheduleEvent) -> Unit = {}
        private var items: List<ScheduleEvent> = emptyList()

        fun submit(list: List<ScheduleEvent>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemCalendarEventBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(private val b: ItemCalendarEventBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(event: ScheduleEvent) {
                b.textTitle.text = event.title

                b.textActivity.text = "활동 · " + event.activityTitle.orEmpty()
                b.textActivity.visibility = if (event.activityTitle.isNullOrBlank()) View.GONE else View.VISIBLE
                b.textRange.text = event.rangeText()
                b.textPlace.text = event.place.orEmpty()
                b.rowPlace.visibility = if (event.place.isNullOrBlank()) View.GONE else View.VISIBLE
                b.viewColor.background = GradientDrawable().apply {
                    cornerRadius = 10f * b.root.resources.displayMetrics.density
                    setColor(event.category.pastel())
                }
                b.root.setOnClickListener { onClick(event) }
                b.root.setOnLongClickListener { onLongClick(event); true }
            }
        }
    }
}
