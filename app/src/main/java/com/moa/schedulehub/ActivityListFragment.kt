package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.activitySummaries
import com.moa.schedulehub.databinding.FragmentActivityListBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch

class ActivityListFragment : Fragment() {
    private var _binding: FragmentActivityListBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: ActivityAdapter
    private val viewModel by lazy {
        ViewModelProvider(
            requireActivity(),
            WorkspaceFactory(requireActivity().application)
        )[WorkspaceViewModel::class.java]
    }

    private var status = ActivityStatus.ACTIVE
    private var query = ""
    private var category: Category? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentActivityListBinding.inflate(
            inflater,
            container,
            false
        )
        return binding.root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)
        // 활동 카드를 클릭하면 상세 화면으로 이동
        adapter = ActivityAdapter(
            onClick = { item -> openActivity(item.activity.id) },
            onLongClick = { item ->
                showActivityActions(item.activity.id, item.activity.title)
                true
            },
        )

        // RecyclerView에 활동 목록 연결
        binding.recyclerActivity.layoutManager =
            LinearLayoutManager(requireContext())
        binding.recyclerActivity.adapter = adapter
        // 카테고리 필터 표시
        showCategories()
        // 진행 중인 활동 표시
        binding.btnActive.setOnClickListener {
            status = ActivityStatus.ACTIVE
            showList()
        }
        // 완료된 활동 표시
        binding.btnCompleted.setOnClickListener {
            status = ActivityStatus.COMPLETED
            showList()
        }

        // 검색어가 변경되면 활동 목록 갱신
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
                ) {
                    query = s.toString()
                    showList()
                }
                override fun afterTextChanged(s: Editable?) {}
            }
        )

        // 상단 검색 버튼 클릭 시 검색창 표시 또는 숨김
        parentFragmentManager.setFragmentResultListener(
            "activitySearch",
            viewLifecycleOwner
        ) { _, _ ->
            binding.editSearch.visibility =
                if (binding.editSearch.visibility == View.GONE) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
        }

        // ViewModel 데이터가 변경되면 활동 목록 갱신
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(
                Lifecycle.State.STARTED
            ) { viewModel.state.collect { showList() }
            }
        }

        showList()
    }

    private fun openActivity(activityId: Long, editOnOpen: Boolean = false) {
        val intent = Intent(requireContext(), ActivityDetailActivity::class.java)
            .putExtra("activityId", activityId)
        if (editOnOpen) intent.putExtra("editOnOpen", true)
        startActivity(intent)
    }

    private fun showActivityActions(activityId: Long, title: String) {
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setItems(arrayOf("수정", "삭제")) { _, action ->
                if (action == 0) {
                    openActivity(activityId, editOnOpen = true)
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("활동 삭제")
                        .setMessage("'$title' 활동과 일정·자료를 함께 삭제할까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("삭제") { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                val error = viewModel.runWrite { deleteActivity(activityId) }
                                Toast.makeText(
                                    requireContext(),
                                    error ?: "활동을 삭제했어요.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        .show()
                }
            }
            .show()
    }

    // 상태, 카테고리, 검색어에 맞는 활동 목록 표시
    private fun showList() {
        if (_binding == null) return

        val workspace = viewModel.state.value.workspace

        val list = workspace.activitySummaries(
            status = status,
            category = category,
            query = query
        )

        // 활동 카드에 연결된 일정 정보 전달
        adapter.update(list, workspace.events)

        // 활동 목록이 비어 있으면 안내 문구 표시
        if (list.isEmpty()) {
            binding.recyclerActivity.visibility = View.GONE
            binding.textEmpty.visibility = View.VISIBLE
        } else {
            binding.recyclerActivity.visibility = View.VISIBLE
            binding.textEmpty.visibility = View.GONE
        }

        binding.textEmpty.text =
            if (status == ActivityStatus.ACTIVE) {
                "진행 중인 활동이 없습니다."
            } else {
                "완료된 활동이 없습니다."
            }

        // 선택한 상태 탭의 글자색 변경
        val blue = Color.parseColor("#78B3DC")
        val gray = Color.parseColor("#A0A4AA")

        binding.btnActive.setTextColor(
            if (status == ActivityStatus.ACTIVE) blue else gray
        )

        binding.btnCompleted.setTextColor(
            if (status == ActivityStatus.COMPLETED) blue else gray
        )

        setTabLine(
            binding.btnActive,
            status == ActivityStatus.ACTIVE
        )

        setTabLine(
            binding.btnCompleted,
            status == ActivityStatus.COMPLETED
        )
    }

    // 선택한 상태 탭에 파란색 표시
    private fun setTabLine(view: TextView, selected: Boolean) {
        val line = GradientDrawable().apply {
            setColor(
                if (selected) Color.parseColor("#78B3DC")
                else Color.TRANSPARENT
            )
        }

        val background = LayerDrawable(arrayOf(line))
        background.setLayerInset(0, 0, dp(35), 0, 0)

        view.background = background
    }

    // dp를 픽셀 단위로 변환
    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    // 카테고리별 필터 버튼 생성
    private fun showCategories() {
        binding.layoutCategories.removeAllViews()

        val items = listOf<Pair<String, Category?>>(
            "전체" to null
        ) + Category.entries.map {
            it.label to it
        }

        items.forEach { (name, item) ->
            val selected = category == item

            val button = TextView(requireContext()).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER

                setPadding(dp(18), 0, dp(18), 0)

                setTextColor(
                    if (selected) Color.WHITE
                    else Color.parseColor("#555555")
                )

                // 선택된 카테고리 버튼의 배경색 변경
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(24).toFloat()

                    setColor(
                        if (selected) {
                            Color.parseColor("#78B3DC")
                        } else {
                            Color.parseColor("#F2F3F5")
                        }
                    )
                }

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(40)
                ).apply {
                    marginEnd = dp(8)
                }

                // 선택한 카테고리로 활동 목록 필터링
                setOnClickListener {
                    category = item
                    showCategories()
                    showList()
                }
            }

            binding.layoutCategories.addView(button)
        }
    }

    // Fragment 화면이 제거될 때 Binding 정리
    override fun onDestroyView() {
        binding.recyclerActivity.adapter = null
        _binding = null
        super.onDestroyView()
    }
}
