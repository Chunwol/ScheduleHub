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

/**
 * 월별 캘린더 탭. 달력은 팀원이 만든 kizitonwose CalendarView 방식 그대로 쓰고,
 * 일정 데이터만 WorkspaceViewModel에서 가져온다. (하단바는 MainActivity가 가지고 있다)
 */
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

        // calendarView.setup(startMonth, endMonth, firstDayOfWeek)
        binding.calendarView.setup(YearMonth.of(1900, 1), YearMonth.of(2100, 12), DayOfWeek.SUNDAY)

        val calendarBinder = object : MonthDayBinder<CalendarDayContainer> {
            override fun create(view: View): CalendarDayContainer = CalendarDayContainer(CalendarMainBinding.bind(view))

            override fun bind(container: CalendarDayContainer, data: CalendarDay) {
                val colors = eventsByDate[data.date].orEmpty().map { it.category.pastel() }
                container.bind(data, selectDay, colors, smallCalendar)
                // 날짜를 누르면 그 날짜를 선택한다
                container.view.setOnClickListener {
                    if (data.position == DayPosition.MonthDate) viewModel.selectDate(data.date)
                }
            }
        }
        binding.calendarView.dayBinder = calendarBinder

        // 옆으로 밀어 달이 바뀌면 제목을 바꾸고, 그 달의 날짜를 선택한다
        binding.calendarView.monthScrollListener = { month ->
            binding.YM.text = "${month.yearMonth.year}년 ${month.yearMonth.monthValue}월"
            if (YearMonth.from(selectDay) != month.yearMonth) {
                val today = LocalDate.now()
                viewModel.selectDate(if (YearMonth.from(today) == month.yearMonth) today else month.yearMonth.atDay(1))
            }
        }

        // 화살표 전, 후 클릭으로 이동
        binding.beforeCalenderBtn.setOnClickListener { moveMonth(-1) }
        binding.afterCalenderBtn.setOnClickListener { moveMonth(1) }

        // 년/월 제목을 누르면 날짜를 골라서 이동
        binding.YM.setOnClickListener {
            val dialogBinding = DatePickerBinding.inflate(layoutInflater)
            dialogBinding.datePicker.updateDate(selectDay.year, selectDay.monthValue - 1, selectDay.dayOfMonth)
            // 확인을 눌렀을 때만 그 날짜로 이동한다 (바깥을 누르거나 뒤로 가면 그대로)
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

        // 다른 날을 보고 있을 때만 보이는 "오늘" 버튼
        binding.btnToday.setOnClickListener { viewModel.selectDate(LocalDate.now()) }

        // 아래 일정 영역을 좌우로 밀면 하루씩 이동한다 (왼쪽으로 밀면 다음 날)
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

    // 캘린더 늘리고 줄이는거
    private fun calendarSize(small: Boolean) {
        //줄였어?
        if (smallCalendar == small) return
        smallCalendar = small
        //다시 캘린더 그림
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
        // 일정이 적어 한 화면에 다 보이면 스크롤되지 않게 하고, 넘칠 때만 등록 버튼에 가리지 않도록 아래 여백을 둔다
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

    // ---- 선택한 날의 일정 카드 ----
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
                // 어느 활동의 일정인지 제목 위에 보여 준다. 활동 없는 일정이면 숨긴다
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
