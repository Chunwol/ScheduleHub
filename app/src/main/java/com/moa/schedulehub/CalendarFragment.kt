package com.moa.schedulehub

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.MonthDayBinder
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.EventFormats
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.CalendarMainBinding
import com.moa.schedulehub.databinding.DatePickerBinding
import com.moa.schedulehub.databinding.FragmentCalendarBinding
import com.moa.schedulehub.databinding.ItemCalendarDayPageBinding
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
    private val dayAdapter = DayPagerAdapter()
    private var calendarPresentation = CalendarPresentation.DEFAULT
    private var calendarHeightAnimator: ValueAnimator? = null
    private var calendarExpansion = 0f
    private var calendarRowHeightPx = 0
    private var calendarViewportHeight = 1f
    private val dayContainers = mutableSetOf<CalendarDayContainer>()
    private var selectDay: LocalDate = LocalDate.now()
    private var eventsByDate: Map<LocalDate, List<ScheduleEvent>> = emptyMap()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.dayPager.adapter = dayAdapter
        binding.dayPager.offscreenPageLimit = 1
        binding.dayPager.setCurrentItem(dayPagerPosition(selectDay), false)
        binding.dayPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val date = dayPagerDate(position)
                if (date != selectDay) viewModel.selectDate(date)
            }
        })

        // calendarView.setup(startMonth, endMonth, firstDayOfWeek)
        binding.calendarView.setup(YearMonth.of(1900, 1), YearMonth.of(2100, 12), DayOfWeek.SUNDAY)
        binding.calendarView.scrollToMonth(YearMonth.from(LocalDate.now()))

        val calendarBinder = object : MonthDayBinder<CalendarDayContainer> {
            override fun create(view: View): CalendarDayContainer =
                CalendarDayContainer(CalendarMainBinding.bind(view)).also { dayContainers.add(it) }

            override fun bind(container: CalendarDayContainer, data: CalendarDay) {
                val dayEvents = eventsByDate[data.date].orEmpty().filter { it.title.isNotBlank() }
                val density = resources.displayMetrics.density
                val expandedRowHeight = calendarRowHeight(
                    maxCalendarHeight(),
                    calendarHeaderHeight(),
                    calendarMonthWeekCount(YearMonth.from(data.date)),
                    (58 * density).toInt(),
                )
                val titles = calendarCellTitles(
                    dayEvents.map { it.title },
                    limit = calendarTitleLimit(expandedRowHeight / density, dayEvents.size),
                )
                val colors = dayEvents.map { it.category.pastel() }
                container.bind(
                    data,
                    selectDay,
                    colors,
                    titles,
                    rowHeightPx = calendarRowHeightPx.takeIf { it > 0 },
                    titleAlpha = calendarExpansion,
                )
                // 날짜를 누르면 그 날짜를 선택한다
                container.view.setOnClickListener {
                    if (data.position == DayPosition.MonthDate) viewModel.selectDate(data.date)
                }
            }
        }
        binding.calendarView.dayBinder = calendarBinder
        binding.calendarSwipeLayout.onDragStart = ::beginCalendarDrag
        binding.calendarSwipeLayout.onDragBy = ::dragCalendarBy
        binding.calendarSwipeLayout.onDragEnd = ::finishCalendarDrag
        applyCalendarPresentation(calendarPresentation)
        binding.root.doOnLayout {
            if (_binding != null) {
                applyCalendarPresentation(calendarPresentation)
                binding.calendarView.notifyCalendarChanged()
            }
        }

        // 옆으로 밀어 달이 바뀌면 제목을 바꾸고, 그 달의 날짜를 선택한다
        binding.calendarView.monthScrollListener = { month ->
            binding.YM.text = "${month.yearMonth.year}년 ${month.yearMonth.monthValue}월"
            if (YearMonth.from(selectDay) != month.yearMonth) {
                val today = LocalDate.now()
                viewModel.selectDate(if (YearMonth.from(today) == month.yearMonth) today else month.yearMonth.atDay(1))
            }
            if (calendarHeightAnimator?.isRunning != true) applyCalendarPresentation(calendarPresentation)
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

        binding.scheduleLayout.isListScrolledAt = ::isDayListScrolledAt
        binding.scheduleLayout.isCalendarCollapsed = { calendarViewportHeight <= 1f }
        binding.scheduleLayout.isOnHandle = { rawX, rawY ->
            val handle = binding.dragHandleSchedule
            val origin = IntArray(2).also(handle::getLocationOnScreen)
            rawX >= origin[0] && rawX < origin[0] + handle.width &&
                rawY >= origin[1] && rawY < origin[1] + handle.height
        }
        binding.scheduleLayout.onDragStart = ::beginCalendarDrag
        binding.scheduleLayout.onDragBy = ::dragCalendarBy
        binding.scheduleLayout.onDragEnd = ::finishCalendarDrag


        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
    }

    private fun applyCalendarPresentation(presentation: CalendarPresentation) {
        calendarPresentation = presentation
        val month = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        binding.calendarSwipeLayout.visibility = View.VISIBLE
        binding.calendarView.visibility = View.VISIBLE
        binding.scheduleLayout.visibility = if (presentation == CalendarPresentation.MONTH) View.GONE else View.VISIBLE
        val height = when (presentation) {
            CalendarPresentation.AGENDA -> 0
            CalendarPresentation.DEFAULT -> defaultCalendarHeight(month)
            CalendarPresentation.MONTH -> maxCalendarHeight()
        }
        setCalendarHeight(height)
    }

    private fun beginCalendarDrag() {
        calendarHeightAnimator?.cancel()
        binding.calendarSwipeLayout.visibility = View.VISIBLE
        binding.calendarView.visibility = View.VISIBLE
        binding.scheduleLayout.visibility = View.VISIBLE
    }

    private fun dragCalendarBy(deltaY: Float) {
        calendarViewportHeight = calendarDraggedHeight(calendarViewportHeight, deltaY, maxCalendarHeight())
        setCalendarHeight(calendarViewportHeight.toInt(), retainDragPosition = true)
    }

    private fun finishCalendarDrag() {
        val month = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        val defaultHeight = defaultCalendarHeight(month)
        val monthHeight = maxCalendarHeight()
        val currentHeight = calendarViewportHeight.toInt()
        val target = calendarPresentationForHeight(currentHeight, 0, defaultHeight, monthHeight)
        val targetHeight = when (target) {
            CalendarPresentation.AGENDA -> 0
            CalendarPresentation.DEFAULT -> defaultHeight
            CalendarPresentation.MONTH -> monthHeight
        }
        calendarHeightAnimator = ValueAnimator.ofInt(currentHeight, targetHeight).apply {
            duration = 240L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                setCalendarHeight(animator.animatedValue as Int)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled && _binding != null) applyCalendarPresentation(target)
                }
            })
            start()
        }
    }

    private fun setCalendarHeight(height: Int, retainDragPosition: Boolean = false) {
        if (!retainDragPosition) calendarViewportHeight = height.toFloat()
        val month = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        val defaultHeight = defaultCalendarHeight(month)
        binding.calendarSwipeLayout.contentMinimumHeight = defaultHeight
        binding.calendarSwipeLayout.alpha = calendarCollapseAlpha(height, defaultHeight)
        val expansion = calendarExpansionProgress(height, defaultHeight, maxCalendarHeight())
        val rowHeightPx = calendarRowHeight(
            height,
            calendarHeaderHeight(),
            calendarMonthWeekCount(month),
            (58 * resources.displayMetrics.density).toInt(),
        )
        calendarExpansion = expansion
        calendarRowHeightPx = rowHeightPx
        val params = binding.calendarSwipeLayout.layoutParams
        val viewportHeight = height.coerceAtLeast(1)
        if (params.height != viewportHeight) {
            params.height = viewportHeight
            binding.calendarSwipeLayout.layoutParams = params
        }
        val dayWidthPx = binding.calendarView.width / 7
        dayContainers.forEach { it.updatePresentation(rowHeightPx, expansion, dayWidthPx) }
    }

    private fun maxCalendarHeight(): Int =
        (binding.root.height - binding.calendarSwipeLayout.top).coerceAtLeast(defaultCalendarHeight(YearMonth.from(selectDay)))

    private fun defaultCalendarHeight(month: YearMonth): Int {
        val rowHeight = (58 * resources.displayMetrics.density).toInt()
        return calendarHeaderHeight() + rowHeight * calendarMonthWeekCount(month)
    }

    private fun calendarHeaderHeight(): Int {
        val measured = binding.week.height + binding.weekLine.height +
            (binding.week.layoutParams as ViewGroup.MarginLayoutParams).let { it.topMargin + it.bottomMargin }
        return if (measured > 0) measured else (30 * resources.displayMetrics.density).toInt()
    }

    private fun openEvent(event: ScheduleEvent) {
        startActivity(
            Intent(requireContext(), ScheduleDetailActivity::class.java)
                .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
        )
    }

    private fun showEventMenu(event: ScheduleEvent) {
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

    private fun isDayListScrolledAt(rawX: Float, rawY: Float): Boolean {
        val pages = binding.dayPager.getChildAt(0) as? RecyclerView ?: return false
        val holder = pages.findViewHolderForAdapterPosition(binding.dayPager.currentItem) as? DayPagerAdapter.Holder
            ?: return false
        val list = holder.b.yesSchedule
        if (!list.isShown) return false
        val location = IntArray(2)
        list.getLocationOnScreen(location)
        val inside = rawX >= location[0] && rawX < location[0] + list.width &&
            rawY >= location[1] && rawY < location[1] + list.height
        return inside && list.canScrollVertically(-1)
    }

    private fun moveMonth(offset: Long) {
        val shown = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        val target = shown.plusMonths(offset)
        val today = LocalDate.now()
        viewModel.selectDate(if (YearMonth.from(today) == target) today else target.atDay(1))
    }

    override fun onDestroyView() {
        calendarHeightAnimator?.cancel()
        calendarHeightAnimator = null
        dayContainers.clear()
        _binding = null
        super.onDestroyView()
    }

    private fun render(state: WorkspaceState) {
        selectDay = state.selectedDate
        val newEvents = state.eventsByDate
        val eventsChanged = newEvents != eventsByDate
        eventsByDate = newEvents

        val month = YearMonth.from(selectDay)
        binding.YM.text = "${month.year}년 ${month.monthValue}월"
        val visibleMonth = binding.calendarView.findFirstVisibleMonth()?.yearMonth ?: YearMonth.from(selectDay)
        if (visibleMonth != month) {
            val distance = kotlin.math.abs(java.time.temporal.ChronoUnit.MONTHS.between(visibleMonth, month))
            if (distance <= 1) binding.calendarView.smoothScrollToMonth(month)
            else binding.calendarView.scrollToMonth(month)
        }
        binding.calendarView.notifyCalendarChanged()

        binding.btnToday.visibility = if (selectDay == LocalDate.now()) View.GONE else View.VISIBLE
        val target = dayPagerPosition(selectDay)
        val current = binding.dayPager.currentItem
        if (eventsChanged) dayAdapter.notifyItemRangeChanged((current - 1).coerceAtLeast(0), 3)
        if (current != target) {
            binding.dayPager.setCurrentItem(target, kotlin.math.abs(target - current) == 1)
        }

        state.error?.let {
            Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    private inner class DayPagerAdapter : RecyclerView.Adapter<DayPagerAdapter.Holder>() {
        override fun getItemCount() = DAY_PAGER_COUNT

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemCalendarDayPageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(dayPagerDate(position))

        inner class Holder(val b: ItemCalendarDayPageBinding) : RecyclerView.ViewHolder(b.root) {
            private val events = EventAdapter(::openEvent).also { it.onLongClick = ::showEventMenu }

            init {
                b.yesSchedule.layoutManager = LinearLayoutManager(b.root.context)
                b.yesSchedule.adapter = events
            }

            fun bind(date: LocalDate) {
                b.selectedDate.text = date.format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREA))
                val dayEvents = eventsByDate[date].orEmpty().sortedBy { it.startAt }
                events.submit(dayEvents)
                b.noSchedule.visibility = if (dayEvents.isEmpty()) View.VISIBLE else View.GONE
                b.yesSchedule.visibility = if (dayEvents.isEmpty()) View.GONE else View.VISIBLE
                // 일정이 적어 한 화면에 다 보이면 스크롤되지 않게 하고, 넘칠 때만 등록 버튼에 가리지 않도록 아래 여백을 둔다
                val rv = b.yesSchedule
                rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, 0)
                rv.post {
                    if (rv.canScrollVertically(1) || rv.canScrollVertically(-1)) {
                        rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, (100 * rv.resources.displayMetrics.density).toInt())
                    }
                }
            }
        }
    }

    // ---- 선택한 날의 일정 카드 ----
    private inner class EventAdapter(private val onClick: (ScheduleEvent) -> Unit) : RecyclerView.Adapter<EventAdapter.Holder>() {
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
                b.textPlace.visibility = if (event.place.isNullOrBlank()) View.GONE else View.VISIBLE
                b.textTime.text = EventFormats.timeOrNull(event.startAt, event.timeSpecified) ?: "종일"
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
