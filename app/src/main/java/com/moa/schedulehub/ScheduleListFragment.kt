package com.moa.schedulehub

import android.content.res.ColorStateList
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
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventFilter
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.FragmentScheduleListBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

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

    private var statusTab: EventFilter? = EventFilter.OPEN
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
        binding.btnAdd.backgroundTintList = ColorStateList.valueOf(
            requireContext().getColor(R.color.import_action),
        )

        // 일정 카드를 클릭하면 상세 화면으로 이동
        adapter = ScheduleAdapter(
            onItemClick = { event ->
                startActivity(
                    Intent(requireContext(), ScheduleDetailActivity::class.java)
                        .putExtra(ReminderContract.EXTRA_EVENT_ID, event.id)
                )
            },
            onItemLongClick = { event ->
                showEventActions(event.id, event.title)
                true
            },
        )

        binding.recyclerSchedule.layoutManager =
            LinearLayoutManager(requireContext())

        binding.recyclerSchedule.adapter = adapter

        // 일정 등록 화면으로 이동
        binding.btnAdd.setOnClickListener {
            startActivity(
                Intent(
                    requireContext(),
                    ImportActivity::class.java
                )
            )
        }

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

        // 상태 버튼을 다시 누르면 필터 해제
        binding.btnIncomplete.setOnClickListener {
            statusTab =
                if (statusTab == EventFilter.OPEN) {
                    null
                } else {
                    EventFilter.OPEN
                }

            lastState?.let(::render)
        }

        binding.btnUpcoming.setOnClickListener {
            statusTab =
                if (statusTab == EventFilter.UPCOMING) {
                    null
                } else {
                    EventFilter.UPCOMING
                }

            lastState?.let(::render)
        }

        binding.btnOngoing.setOnClickListener {
            statusTab =
                if (statusTab == EventFilter.ONGOING) {
                    null
                } else {
                    EventFilter.ONGOING
                }

            lastState?.let(::render)
        }

        binding.btnCompleted.setOnClickListener {
            statusTab =
                if (statusTab == EventFilter.DONE) {
                    null
                } else {
                    EventFilter.DONE
                }

            lastState?.let(::render)
        }

        binding.editSearch.setOnEditorActionListener {
                v, actionId, event ->

            val enter =
                event?.keyCode ==
                        android.view.KeyEvent.KEYCODE_ENTER &&
                        event.action ==
                        android.view.KeyEvent.ACTION_DOWN

            if (
                actionId ==
                android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                actionId ==
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                enter
            ) {
                v.clearFocus()

                (
                        requireContext().getSystemService(
                            android.content.Context.INPUT_METHOD_SERVICE
                        ) as android.view.inputmethod.InputMethodManager
                        ).hideSoftInputFromWindow(
                        v.windowToken,
                        0
                    )
                true
            } else {
                false
            }
        }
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

    private fun showEventActions(eventId: Long, title: String) {
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setItems(arrayOf("수정", "삭제")) { _, action ->
                if (action == 0) {
                    startActivity(
                        Intent(requireContext(), ScheduleEditActivity::class.java)
                            .putExtra(ReminderContract.EXTRA_EVENT_ID, eventId)
                    )
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("일정 삭제")
                        .setMessage("'$title' 일정을 삭제할까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("삭제") { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                val error = viewModel.runWrite { deleteEvent(eventId) }
                                Toast.makeText(
                                    requireContext(),
                                    error ?: "일정을 삭제했어요.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        .show()
                }
            }
            .show()
    }

    // 상태, 카테고리, 검색어에 맞는 일정 표시
    private fun render(state: WorkspaceState) {
        lastState = state

        val events = state.workspace.events
            .filter {
                it.isVisible || it.phase(state.now).isFinished
            }
            .filter {
                statusTab == null ||
                        statusTab!!.matches(it.phase(state.now))
            }
            .filter {
                category == null || it.category == category
            }
            .filter {
                it.title.contains(query, ignoreCase = true)
            }
            .sortedBy { it.startAt }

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
        binding.btnIncomplete.isSelected =
            statusTab == EventFilter.OPEN

        binding.btnIncomplete.setTextColor(
            if (binding.btnIncomplete.isSelected) {
                Color.rgb(120, 179, 220)
            } else {
                Color.GRAY
            }
        )

        binding.btnUpcoming.isSelected = statusTab == EventFilter.UPCOMING

        binding.btnUpcoming.setTextColor(
            if (binding.btnUpcoming.isSelected) {
                Color.rgb(120, 179, 220)
            } else {
                Color.GRAY
            }
        )

        binding.btnOngoing.isSelected = statusTab == EventFilter.ONGOING

        binding.btnOngoing.setTextColor(
            if (binding.btnOngoing.isSelected) {
                Color.rgb(120, 179, 220)
            } else {
                Color.GRAY
            }
        )
        binding.btnCompleted.isSelected = statusTab == EventFilter.DONE

        binding.btnCompleted.setTextColor(
            if (binding.btnCompleted.isSelected) {
                Color.rgb(120, 179, 220)
            } else {
                Color.GRAY
            }
        )

        state.error?.let {
            Toast.makeText(
                requireContext(),
                it,
                Toast.LENGTH_SHORT
            ).show()

            viewModel.clearError()
        }
    }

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
