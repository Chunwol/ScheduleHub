package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventFilter
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.scheduleListOrder
import com.moa.schedulehub.core.model.withStatus
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.FragmentScheduleListBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.time.LocalDateTime

class ScheduleListFragment : Fragment() {
    private var _binding: FragmentScheduleListBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: ScheduleAdapter
    private val viewModel by lazy {
        ViewModelProvider(
            requireActivity(),
            WorkspaceFactory(requireActivity().application)
        )[WorkspaceViewModel::class.java]
    }

    private var statusTab: EventFilter = EventFilter.TODO
    private var category: Category? = null
    private var query = ""
    private var lastState: WorkspaceState? = null

    private val categoryNames =
        listOf("전체") + Category.entries.map { it.label }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentScheduleListBinding.inflate(
            inflater,
            container,
            false
        )
        return binding.root
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)

        // 일정 카드를 클릭하면 상세 화면으로 이동
        adapter = ScheduleAdapter { event ->
            startActivity(
                Intent(
                    requireContext(),
                    ScheduleDetailActivity::class.java
                ).putExtra(
                    ReminderContract.EXTRA_EVENT_ID,
                    event.id
                )
            )
        }

        binding.recyclerSchedule.layoutManager =
            LinearLayoutManager(requireContext())

        adapter.onItemLongClick = { event ->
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
        binding.recyclerSchedule.adapter = adapter
        adapter.onToggleDone = ::toggleDone

        val tabSwipe = TabSwipe(binding.recyclerSchedule, ::moveTab)
        binding.recyclerSchedule.addOnItemTouchListener(tabSwipe)
        binding.emptyLayout.setOnTouchListener(tabSwipe)

        // 카테고리 목록을 Spinner에 표시
        val spinnerAdapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            categoryNames
        )

        spinnerAdapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        )

        binding.spinnerCategory.adapter = spinnerAdapter

        binding.spinnerCategory.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {

                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    selectCategory(position)
                }

                override fun onNothingSelected(
                    parent: AdapterView<*>?
                ) {}
            }

        showCategoryChips()

        binding.btnTodo.setOnClickListener { showTab(EventFilter.TODO) }
        binding.btnPast.setOnClickListener { showTab(EventFilter.PAST) }
        binding.btnCompleted.setOnClickListener { showTab(EventFilter.DONE) }

        // 상단 검색 버튼으로 검색창 표시 또는 숨김. 숨길 때는 검색어도 비운다
        parentFragmentManager.setFragmentResultListener("scheduleSearch", viewLifecycleOwner) { _, _ ->
            val show = binding.searchBar.visibility == View.GONE
            binding.searchBar.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                binding.editSearch.focusAndShowKeyboard()
            } else {
                binding.editSearch.setText("")
                binding.editSearch.hideKeyboard()
            }
        }

        binding.editSearch.hideKeyboardOnSearch()
        binding.editSearch.addTextChangedListener(
            object : TextWatcher {

                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {}

                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty().trim()
                    lastState?.let(::render)
                }
            }
        )

        // 데이터와 현재 시간에 따라 일정 목록 반영
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(
                Lifecycle.State.STARTED
            ) {
                launch {
                    viewModel.state.collect(::render)
                }

                launch {
                    while (true) {
                        viewModel.refreshTime()
                        kotlinx.coroutines.delay(60_000)
                    }
                }
            }
        }
    }

    // 상태, 카테고리, 검색어에 맞는 일정 표시
    private fun render(state: WorkspaceState) {
        lastState = state

        val events = state.workspace.events
            .filter {
                it.isVisible || it.phase(state.now).isFinished
            }
            .filter {
                statusTab.matches(it.phase(state.now))
            }
            .filter {
                category == null || it.category == category
            }
            .filter { event ->
                listOf(event.title, event.activityTitle, event.place, event.memo)
                    .any { it.orEmpty().contains(query, ignoreCase = true) }
            }
            .let { scheduleListOrder(it, state.now, statusTab) }

        adapter.submitList(events, state.now)

        val empty = events.isEmpty()

        binding.recyclerSchedule.visibility =
            if (empty) View.GONE else View.VISIBLE

        binding.emptyLayout.visibility =
            if (empty) View.VISIBLE else View.GONE

        val searching = query.isNotEmpty()

        binding.textSearchGuide.visibility =
            if (empty && searching) View.VISIBLE else View.GONE

        // 검색 결과나 일정이 없을 때 안내 문구 표시
        if (empty) {
            binding.textEmpty.text = when {
                searching -> "검색 결과가 없습니다."
                state.workspace.events.isEmpty() ->
                    "등록된 일정이 없습니다."
                else -> "해당 일정이 없습니다."
            }
        }

        // 선택한 상태 탭의 색상 변경
        statusButtons().forEach { (button, filter) ->
            button.isSelected = statusTab == filter
            button.setTextColor(if (button.isSelected) Color.rgb(120, 179, 220) else Color.GRAY)
        }

        state.error?.let {
            Toast.makeText(
                requireContext(),
                it,
                Toast.LENGTH_SHORT
            ).show()

            viewModel.clearError()
        }
    }

    private fun toggleDone(event: ScheduleEvent) {
        val now = lastState?.now ?: LocalDateTime.now()
        val before = event.status
        val completing = before != EventStatus.COMPLETED
        val next = if (completing) EventStatus.COMPLETED else EventStatus.ACTIVE
        viewLifecycleOwner.lifecycleScope.launch {
            val error = viewModel.runWrite { setEventStatus(event.id, next) }
            val root = _binding?.root ?: return@launch
            if (error != null) {
                Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val target = EventFilter.of(event.withStatus(next).phase(now))
            val verb = if (completing) "옮겼어요" else "돌려보냈어요"
            Snackbar.make(root, "'${event.title}' ${target.label}로 $verb", 4000)
                .setAction("되돌리기") {
                    viewLifecycleOwner.lifecycleScope.launch {
                        viewModel.runWrite { setEventStatus(event.id, before) }
                    }
                }
                .setActionTextColor(Color.rgb(159, 208, 240))
                .setAnchorView(requireActivity().findViewById<View>(R.id.fabAdd))
                .show()
        }
    }

    private fun showTab(filter: EventFilter) {
        statusTab = filter
        lastState?.let(::render)
    }

    private fun moveTab(toNext: Boolean) {
        val next = statusTab.swiped(toNext)
        if (next == statusTab) return
        statusTab = next
        lastState?.let(::render)
        val list = binding.recyclerSchedule
        list.animate().cancel()
        list.translationX = list.width * (if (toNext) 0.25f else -0.25f)
        list.alpha = 0f
        list.animate().translationX(0f).alpha(1f).setDuration(200L).start()
    }

    private fun statusButtons() = listOf(
        binding.btnTodo to EventFilter.TODO,
        binding.btnPast to EventFilter.PAST,
        binding.btnCompleted to EventFilter.DONE,
    )

    private fun selectCategory(position: Int) {
        category =
            if (position == 0) {
                null
            } else {
                Category.entries[position - 1]
            }

        binding.spinnerCategory.setSelection(position)
        showCategoryChips()
        lastState?.let(::render)
    }

    // 카테고리별 필터 버튼 생성
    private fun showCategoryChips() {
        binding.categoryChips.removeAllViews()

        categoryNames.forEachIndexed { index, name ->
            val selected =
                (category?.ordinal?.plus(1) ?: 0) == index

            val tab = TextView(requireContext()).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER

                setPadding(dp(18), 0, dp(18), 0)

                setTextColor(
                    if (selected) {
                        Color.WHITE
                    } else {
                        Color.parseColor("#777777")
                    }
                )

                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()

                    setColor(
                        Color.parseColor(
                            if (selected) "#78B3DC"
                            else "#F3F5F7"
                        )
                    )
                }

                setOnClickListener {
                    selectCategory(index)
                }
            }

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            )

            params.setMargins(dp(4), 0, dp(4), 0)
            binding.categoryChips.addView(tab, params)
        }
    }

    private fun dp(value: Int) =
        (value * resources.displayMetrics.density).toInt()
}
