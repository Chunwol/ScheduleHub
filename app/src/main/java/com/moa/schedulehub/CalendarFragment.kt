package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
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

        binding.btnPrev.setOnClickListener { changeMonth(-1) }
        binding.btnNext.setOnClickListener { changeMonth(1) }
        setUpSwipe()
        binding.btnAdd.setOnClickListener { startActivity(Intent(requireContext(), ImportActivity::class.java)) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
    }

    /** 달력 영역을 좌우로 밀면 월 이동, 아래 선택한 날 영역을 밀면 하루 이동 */
    private fun setUpSwipe() {
        val density = resources.displayMetrics.density
        val detector = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dx) < 80 * density || kotlin.math.abs(dx) < kotlin.math.abs(dy) * 1.5f) return false
                val step = if (dx < 0) 1 else -1 // 왼쪽으로 밀면 다음
                // 목록 안에서 시작한 터치는 좌표 기준이 달라서 화면 절대 좌표(rawY)로 비교한다
                val divider = IntArray(2).also { binding.divider.getLocationOnScreen(it) }
                if (e1.rawY < divider[1]) changeMonth(step) else changeDay(step)
                return true
            }
        })
        // 자식(날짜 칸·카드)이 터치를 먼저 받아도 밀기는 읽는다. 클릭은 그대로 동작한다.
        val watcher = object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                return false
            }
        }
        binding.recyclerDays.addOnItemTouchListener(watcher)
        binding.recyclerDayEvents.addOnItemTouchListener(watcher)
        binding.root.setOnTouchListener { _, e -> detector.onTouchEvent(e) }
    }

    private fun changeMonth(step: Int) = slide(binding.recyclerDays, step) { viewModel.moveMonth(step.toLong()) }

    private fun changeDay(step: Int) = slide(binding.recyclerDayEvents, step) {
        viewModel.selectDate(viewModel.state.value.selectedDate.plusDays(step.toLong()))
    }

    private var sliding = false

    /**
     * 페이지 넘기듯 이동한다: 지금 화면을 사진으로 찍어 밀어내고, 같은 순간에 바뀐 새 화면이 반대쪽에서 들어온다.
     * (사라졌다 나타나는 게 아니라 두 화면이 이어서 움직인다)
     */
    private fun slide(view: View, step: Int, change: () -> Unit) {
        if (sliding || view.width == 0 || view.height == 0) { change(); return }
        sliding = true
        val width = view.width.toFloat()
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val ghost = android.widget.ImageView(requireContext()).apply {
            setImageBitmap(bitmap)
            layout(view.left, view.top, view.right, view.bottom)
        }
        val overlay = binding.root.overlay
        overlay.add(ghost)

        change()
        view.translationX = step * width
        val duration = 220L
        ghost.animate().translationX(-step * width).setDuration(duration)
            .withEndAction { overlay.remove(ghost); sliding = false }.start()
        view.animate().translationX(0f).setDuration(duration).start()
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
