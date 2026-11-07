package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.VelocityTracker
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.MonthGrid
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.FragmentCalendarBinding
import com.moa.schedulehub.databinding.ItemCalendarDayBinding
import com.moa.schedulehub.databinding.ItemCalendarEventBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 월별 캘린더 탭 (하단바는 MainActivity가 가지고 있다) */
class CalendarFragment : Fragment() {
    private var _binding: FragmentCalendarBinding? = null
    private val binding get() = _binding!!
    private val viewModel by lazy {
        ViewModelProvider(requireActivity(), WorkspaceFactory(requireActivity().application))[WorkspaceViewModel::class.java]
    }
    private lateinit var dayAdapter: DayAdapter
    private lateinit var eventAdapter: EventAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        dayAdapter = DayAdapter { viewModel.selectDate(it) }
        binding.recyclerDays.layoutManager = GridLayoutManager(requireContext(), 7)
        binding.recyclerDays.adapter = dayAdapter

        eventAdapter = EventAdapter { event ->
            startActivity(
                Intent(requireContext(), ScheduleDetailActivity::class.java)
                    .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
            )
        }
        binding.recyclerDayEvents.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerDayEvents.adapter = eventAdapter

        binding.btnPrev.setOnClickListener { autoSlide(Region.MONTH, -1) }
        binding.btnNext.setOnClickListener { autoSlide(Region.MONTH, 1) }
        setUpSwipe()
        binding.btnAdd.setOnClickListener { startActivity(Intent(requireContext(), ImportActivity::class.java)) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
    }

    // ---- 좌우로 끌어서 월/일 이동 ----
    // 달력 영역을 끌면 월, 아래 선택한 날 영역을 끌면 하루가 바뀐다.
    // 손가락을 따라 움직이고, 반대쪽에 이전/다음 화면이 미리 보이며, 일정 거리 이상 끌어야 넘어간다.

    private enum class Region { MONTH, DAY }

    private class Drag(val region: Region, val downX: Float, val downY: Float) {
        var started = false
        var dir = 0
        var dx = 0f
        var peek: View? = null
        val velocity: VelocityTracker = VelocityTracker.obtain()
    }

    private var drag: Drag? = null
    private var busy = false
    private var pendingSettle: (() -> Unit)? = null

    private fun setUpSwipe() {
        // 날짜 칸·일정 카드가 터치를 먼저 받아도 끌기는 읽고, 끌기가 시작되면 클릭 대신 가져간다
        val listener = object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent) = onDragTouch(e)
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { onDragTouch(e) }
            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
        }
        binding.recyclerDays.addOnItemTouchListener(listener)
        binding.recyclerDayEvents.addOnItemTouchListener(listener)
        // 일정이 없어서 빈 곳을 눌러도 받도록 항상 true
        binding.root.setOnTouchListener { _, e -> onDragTouch(e); true }
    }

    private fun movingViews(region: Region): List<View> =
        if (region == Region.MONTH) listOf(binding.recyclerDays) else listOf(binding.recyclerDayEvents, binding.textNoEvents)

    private fun areaOf(region: Region): android.graphics.Rect = if (region == Region.MONTH) {
        android.graphics.Rect(0, binding.recyclerDays.top, binding.root.width, binding.recyclerDays.bottom)
    } else {
        android.graphics.Rect(0, binding.selectedRow.bottom, binding.root.width, binding.recyclerDayEvents.bottom)
    }

    private fun onDragTouch(e: MotionEvent): Boolean {
        if (busy) return drag?.started == true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val divider = IntArray(2).also { binding.divider.getLocationOnScreen(it) }
                val region = if (e.rawY < divider[1]) Region.MONTH else Region.DAY
                drag = Drag(region, e.rawX, e.rawY).also { it.velocity.addMovement(e) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val d = drag ?: return false
                d.velocity.addMovement(e)
                val dx = e.rawX - d.downX
                val dy = e.rawY - d.downY
                if (!d.started) {
                    val slop = android.view.ViewConfiguration.get(requireContext()).scaledTouchSlop
                    if (kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) d.started = true else return false
                }
                updateDrag(d, dx)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val d = drag ?: return false
                drag = null
                if (!d.started) { d.velocity.recycle(); return false }
                d.velocity.addMovement(e)
                d.velocity.computeCurrentVelocity(1000)
                val vx = d.velocity.xVelocity
                d.velocity.recycle()
                val width = binding.root.width.toFloat()
                val density = resources.displayMetrics.density
                val far = kotlin.math.abs(d.dx) > width * 0.3f
                val fast = kotlin.math.abs(vx) > 900 * density && vx * d.dx > 0
                if (e.actionMasked == MotionEvent.ACTION_UP && (far || fast)) {
                    commit(d.region, d.dir, d.peek!!, d.dx)
                } else {
                    cancel(d)
                }
                return true
            }
        }
        return false
    }

    private fun updateDrag(d: Drag, rawDx: Float) {
        val width = binding.root.width.toFloat()
        val dx = rawDx.coerceIn(-width, width)
        val dir = if (dx < 0) 1 else -1 // 왼쪽으로 끌면 다음, 오른쪽으로 끌면 이전
        if (d.peek == null || d.dir != dir) {
            d.peek?.let { binding.root.overlay.remove(it) }
            d.dir = dir
            d.peek = makePeek(d.region, dir)
        }
        d.dx = dx
        place(d.region, d.peek!!, dir, dx)
    }

    /** 끄는 중인 화면과 미리 보이는 이웃 화면의 위치 */
    private fun place(region: Region, peek: View, dir: Int, dx: Float) {
        val width = binding.root.width.toFloat()
        movingViews(region).forEach { it.translationX = dx }
        peek.translationX = dx + dir * width
    }

    /** 이전/다음 달(또는 날)의 모습을 미리 만들어 오버레이에 올려 둔다 */
    private fun makePeek(region: Region, dir: Int): View {
        val ctx = requireContext()
        val state = viewModel.state.value
        val area = areaOf(region)
        val density = resources.displayMetrics.density
        val peek: View = if (region == Region.MONTH) {
            val month = state.month.plusMonths(dir.toLong())
            val today = state.now.toLocalDate()
            val selected = if (java.time.YearMonth.from(today) == month) today else month.atDay(1)
            RecyclerView(ctx).apply {
                layoutManager = GridLayoutManager(ctx, 7)
                adapter = DayAdapter {}.also { it.submit(MonthGrid.of(month), state.eventsByDate, selected, today) }
            }
        } else {
            val events = state.eventsByDate[state.selectedDate.plusDays(dir.toLong())].orEmpty().sortedBy { it.startAt }
            android.widget.FrameLayout(ctx).apply {
                addView(
                    RecyclerView(ctx).apply {
                        layoutManager = LinearLayoutManager(ctx)
                        adapter = EventAdapter {}.also { it.submit(events) }
                        clipToPadding = false
                        setPadding(0, 0, 0, (80 * density).toInt())
                    },
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
                if (events.isEmpty()) {
                    val params = android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = (28 * density).toInt() }
                    addView(
                        android.widget.TextView(ctx).apply {
                            text = binding.textNoEvents.text
                            gravity = android.view.Gravity.CENTER
                            textSize = 14f
                            setTextColor(Color.parseColor("#999999"))
                        },
                        params,
                    )
                }
            }
        }
        binding.root.overlay.add(peek)
        peek.measure(
            View.MeasureSpec.makeMeasureSpec(area.width(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(area.height(), View.MeasureSpec.EXACTLY),
        )
        peek.layout(area.left, area.top, area.right, area.bottom)
        return peek
    }

    /** 놓은 자리에서 끝까지 넘긴다 */
    private fun commit(region: Region, dir: Int, peek: View, fromDx: Float) {
        busy = true
        val width = binding.root.width.toFloat()
        val target = -dir * width
        val left = kotlin.math.abs(target - fromDx) / width
        android.animation.ValueAnimator.ofFloat(fromDx, target).apply {
            duration = (60 + 200 * left).toLong()
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { place(region, peek, dir, it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = settle(region, dir, peek)
            })
        }.start()
    }

    /** 기준 거리를 못 넘었으면 제자리로 */
    private fun cancel(d: Drag) {
        val peek = d.peek ?: return
        busy = true
        android.animation.ValueAnimator.ofFloat(d.dx, 0f).apply {
            duration = 180
            addUpdateListener { place(d.region, peek, d.dir, it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    binding.root.overlay.remove(peek)
                    busy = false
                }
            })
        }.start()
    }

    /** 실제 값을 바꾸고, 새 화면이 그려질 때까지 미리 보기를 그대로 둬서 깜빡임을 막는다 */
    private fun settle(region: Region, dir: Int, peek: View) {
        val views = movingViews(region)
        views.forEach { it.alpha = 0f; it.translationX = 0f }
        pendingSettle = {
            views.forEach { it.alpha = 1f }
            binding.root.overlay.remove(peek)
            busy = false
        }
        if (region == Region.MONTH) viewModel.moveMonth(dir.toLong())
        else viewModel.selectDate(viewModel.state.value.selectedDate.plusDays(dir.toLong()))
        binding.root.postDelayed({ finishSettle() }, 400)
    }

    private fun finishSettle() {
        pendingSettle?.let { pendingSettle = null; it() }
    }

    /** 위/아래 화살표 버튼: 끌기와 같은 모양으로 넘긴다 */
    private fun autoSlide(region: Region, dir: Int) {
        if (busy) return
        val peek = makePeek(region, dir)
        place(region, peek, dir, 0f)
        commit(region, dir, peek, 0f)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun render(state: WorkspaceState) {
        binding.textMonth.text = "${state.month.year}년 ${state.month.monthValue}월"
        dayAdapter.submit(state.cells, state.eventsByDate, state.selectedDate, state.now.toLocalDate())

        val day = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREA)
        binding.textSelectedDate.text = state.selectedDate.format(day)
        val events = state.selectedEvents
        binding.textCount.text = if (events.isEmpty()) "" else "일정 ${events.size}개"
        binding.textNoEvents.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE
        eventAdapter.submit(events)
        // 끌어서 넘긴 직후라면 새 내용이 들어갔으니 미리 보기를 걷어낸다
        view?.post { finishSettle() }

        state.error?.let {
            Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    // ---- 달력 칸 ----
    private class DayAdapter(private val onClick: (LocalDate) -> Unit) : RecyclerView.Adapter<DayAdapter.Holder>() {
        private var cells: List<MonthGrid.Cell> = emptyList()
        private var byDate: Map<LocalDate, List<ScheduleEvent>> = emptyMap()
        private var selected: LocalDate = LocalDate.now()
        private var today: LocalDate = LocalDate.now()

        fun submit(cells: List<MonthGrid.Cell>, byDate: Map<LocalDate, List<ScheduleEvent>>, selected: LocalDate, today: LocalDate) {
            this.cells = cells
            this.byDate = byDate
            this.selected = selected
            this.today = today
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemCalendarDayBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = cells.size

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(cells[position])

        inner class Holder(private val b: ItemCalendarDayBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(cell: MonthGrid.Cell) {
                val date = cell.date
                b.textDay.text = date.dayOfMonth.toString()
                val isSelected = date == selected
                b.textDay.background = if (isSelected) b.root.context.getDrawable(R.drawable.bg_day_selected) else null
                b.textDay.setTypeface(null, if (date == today) Typeface.BOLD else Typeface.NORMAL)
                val base = when (date.dayOfWeek) {
                    DayOfWeek.SUNDAY -> Color.parseColor("#C0504D")
                    DayOfWeek.SATURDAY -> Color.parseColor("#2F8FD8")
                    else -> Color.parseColor("#222222")
                }
                b.textDay.setTextColor(
                    when {
                        isSelected -> Color.WHITE
                        !cell.inMonth -> (base and 0x00FFFFFF) or 0x55000000
                        else -> base
                    }
                )

                // 분류 색 점 (최대 3개), 나머지는 +N
                val events = byDate[date].orEmpty()
                val colors = events.map { it.category.pastel() }.distinct().take(3)
                val dots = SpannableStringBuilder()
                colors.forEach {
                    val start = dots.length
                    dots.append("●")
                    dots.setSpan(ForegroundColorSpan(it), start, dots.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                b.textDots.text = dots
                b.textMore.text = if (events.size > 3) "+${events.size - 3}" else ""
                b.root.setOnClickListener { onClick(date) }
            }
        }
    }

    // ---- 선택한 날의 일정 카드 ----
    private class EventAdapter(private val onClick: (ScheduleEvent) -> Unit) : RecyclerView.Adapter<EventAdapter.Holder>() {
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
                b.textRange.text = "📅 " + event.rangeText()
                b.textPlace.text = "📍 " + event.place.orEmpty()
                b.textPlace.visibility = if (event.place.isNullOrBlank()) View.GONE else View.VISIBLE
                b.viewColor.background = GradientDrawable().apply {
                    cornerRadius = 8f * b.root.resources.displayMetrics.density
                    setColor(event.category.pastel())
                }
                b.root.setOnClickListener { onClick(event) }
            }
        }
    }
}
