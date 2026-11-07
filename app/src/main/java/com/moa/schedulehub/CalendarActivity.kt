package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.MonthGrid
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityCalendarBinding
import com.moa.schedulehub.databinding.ItemCalendarDayBinding
import com.moa.schedulehub.databinding.ItemCalendarEventBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 월별 캘린더 화면 */
class CalendarActivity : AppCompatActivity() {
    private lateinit var binding: ActivityCalendarBinding
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }
    private lateinit var dayAdapter: DayAdapter
    private lateinit var eventAdapter: EventAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityCalendarBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        dayAdapter = DayAdapter { viewModel.selectDate(it) }
        binding.recyclerDays.layoutManager = GridLayoutManager(this, 7)
        binding.recyclerDays.adapter = dayAdapter

        eventAdapter = EventAdapter { event ->
            startActivity(
                Intent(this, ScheduleDetailActivity::class.java)
                    .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
            )
        }
        binding.recyclerDayEvents.layoutManager = LinearLayoutManager(this)
        binding.recyclerDayEvents.adapter = eventAdapter

        binding.btnPrev.setOnClickListener { viewModel.moveMonth(-1) }
        binding.btnNext.setOnClickListener { viewModel.moveMonth(1) }
        binding.btnAdd.setOnClickListener { startActivity(Intent(this, ImportActivity::class.java)) }

        binding.navSchedule.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            finish()
        }
        binding.navActivity.setOnClickListener { notReady("활동") }
        binding.navMy.setOnClickListener { startActivity(Intent(this, AiSettingsActivity::class.java)) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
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
            Toast.makeText(this, it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    private fun notReady(name: String) =
        Toast.makeText(this, "$name 화면 연결 전입니다.", Toast.LENGTH_SHORT).show()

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
