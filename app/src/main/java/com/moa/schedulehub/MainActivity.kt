package com.moa.schedulehub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventFilter
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityMainBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

/** 일정 목록 화면 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: ScheduleAdapter
    private val viewModel by viewModels<WorkspaceViewModel> { WorkspaceFactory(application) }

    // Moa처럼 상태 탭을 아무것도 안 골랐으면 모든 일정을 보여 준다
    private var statusTab: EventFilter? = null
    private var category: Category? = null
    private var query = ""
    private var lastState: WorkspaceState? = null

    // "전체" + 분류 여섯 가지
    private val categoryNames = listOf("전체") + Category.entries.map { it.label }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        requestNotificationPermission()

        adapter = ScheduleAdapter { event ->
            startActivity(
                Intent(this, ScheduleDetailActivity::class.java)
                    .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
            )
        }
        binding.recyclerSchedule.layoutManager = LinearLayoutManager(this)
        binding.recyclerSchedule.adapter = adapter

        binding.btnAdd.setOnClickListener {
            startActivity(Intent(this, ImportActivity::class.java))
        }

        val spinnerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, categoryNames)
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerCategory.adapter = spinnerAdapter
        binding.spinnerCategory.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) =
                selectCategory(position)
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        showCategoryChips()

        // 같은 탭을 다시 누르면 선택이 풀린다
        mapOf(
            binding.btnIncomplete to EventFilter.OPEN,
            binding.btnUpcoming to EventFilter.UPCOMING,
            binding.btnOngoing to EventFilter.ONGOING,
            binding.btnCompleted to EventFilter.DONE,
        ).forEach { (button, filter) ->
            button.setOnClickListener {
                statusTab = if (statusTab == filter) null else filter
                lastState?.let(::render)
            }
        }

        binding.editSearch.doAfterTextChanged {
            query = it?.toString().orEmpty().trim()
            lastState?.let(::render)
        }

        binding.navCalendar.setOnClickListener { startActivity(Intent(this, CalendarActivity::class.java)) }
        binding.navActivity.setOnClickListener { notReady("활동") }
        binding.navMy.setOnClickListener { startActivity(Intent(this, AiSettingsActivity::class.java)) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect(::render) }
                // 날짜가 바뀌거나 일정이 끝나면 상태만 다시 계산한다
                launch {
                    while (true) {
                        viewModel.refreshTime()
                        kotlinx.coroutines.delay(60_000)
                    }
                }
            }
        }
    }

    private fun render(state: WorkspaceState) {
        lastState = state
        val events = state.workspace.events
            .filter { it.isVisible || it.phase(state.now) == EventPhase.DONE }
            .filter { statusTab == null || statusTab!!.matches(it.phase(state.now)) && (statusTab != EventFilter.OPEN || it.completedAt == null) }
            .filter { category == null || it.category == category }
            .filter { it.title.contains(query, ignoreCase = true) }
            .sortedBy { it.startAt }
        adapter.submitList(events, state.now)

        val empty = events.isEmpty()
        binding.recyclerSchedule.visibility = if (empty) View.GONE else View.VISIBLE
        binding.emptyLayout.visibility = if (empty) View.VISIBLE else View.GONE
        val searching = query.isNotEmpty()
        binding.textSearchGuide.visibility = if (empty && searching) View.VISIBLE else View.GONE
        if (empty) {
            binding.textEmpty.text = when {
                searching -> "검색 결과가 없습니다."
                state.workspace.events.isEmpty() -> "등록된 일정이 없습니다."
                else -> "해당 일정이 없습니다."
            }
        }

        mapOf(
            binding.btnIncomplete to EventFilter.OPEN,
            binding.btnUpcoming to EventFilter.UPCOMING,
            binding.btnOngoing to EventFilter.ONGOING,
            binding.btnCompleted to EventFilter.DONE,
        ).forEach { (button, filter) ->
            button.isSelected = statusTab == filter
            button.setTextColor(if (button.isSelected) Color.rgb(120, 179, 220) else Color.GRAY)
        }

        state.error?.let {
            Toast.makeText(this, it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    private fun selectCategory(position: Int) {
        category = if (position == 0) null else Category.entries[position - 1]
        binding.spinnerCategory.setSelection(position)
        showCategoryChips()
        lastState?.let(::render)
    }

    private fun showCategoryChips() {
        binding.categoryChips.removeAllViews()
        categoryNames.forEachIndexed { index, name ->
            val selected = (category?.ordinal?.plus(1) ?: 0) == index
            val tab = TextView(this).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(18), 0, dp(18), 0)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#777777"))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(Color.parseColor(if (selected) "#78B3DC" else "#F3F5F7"))
                }
                setOnClickListener { selectCategory(index) }
            }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32))
            params.setMargins(dp(4), 0, dp(4), 0)
            binding.categoryChips.addView(tab, params)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }
    }

    private fun notReady(name: String) =
        Toast.makeText(this, "$name 화면 연결 전입니다.", Toast.LENGTH_SHORT).show()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
