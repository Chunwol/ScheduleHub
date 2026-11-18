package com.moa.schedulehub

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.ActivityFolder
import com.moa.schedulehub.core.model.ActivityStatus
import com.moa.schedulehub.core.model.ActivitySummary
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.activitySummaries
import com.moa.schedulehub.core.model.dday
import com.moa.schedulehub.databinding.FragmentActivityListBinding
import com.moa.schedulehub.databinding.ItemActivityBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceState
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import com.moa.schedulehub.widget.ddayColor
import com.moa.schedulehub.widget.ddayText
import kotlinx.coroutines.launch

/** 활동 탭. 진행 중 / 완료 탭과 분류 칩으로 거른 활동 카드를 보여 준다 */
class ActivityListFragment : Fragment() {
    private var _binding: FragmentActivityListBinding? = null
    private val binding get() = _binding!!
    private val viewModel by lazy {
        ViewModelProvider(requireActivity(), WorkspaceFactory(requireActivity().application))[WorkspaceViewModel::class.java]
    }
    private lateinit var adapter: CardAdapter

    private var status = ActivityStatus.ACTIVE
    private var category: Category? = null
    private var lastState: WorkspaceState? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentActivityListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = CardAdapter { card ->
            startActivity(
                Intent(requireContext(), ActivityDetailActivity::class.java).putExtra(EXTRA_ACTIVITY_ID, card.activity.id)
            )
        }
        binding.recyclerActivity.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerActivity.adapter = adapter

        binding.tabActive.setOnClickListener { status = ActivityStatus.ACTIVE; lastState?.let(::render) }
        binding.tabDone.setOnClickListener { status = ActivityStatus.COMPLETED; lastState?.let(::render) }
        binding.btnNewActivity.setOnClickListener { askNewActivity() }
        showCategoryChips()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect(::render)
            }
        }
    }

    private fun render(state: WorkspaceState) {
        lastState = state
        val cards = state.workspace.activitySummaries(status, category, "", state.now)
        adapter.submit(cards, state)
        val empty = cards.isEmpty()
        binding.recyclerActivity.visibility = if (empty) View.GONE else View.VISIBLE
        binding.textEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.textEmpty.text = when {
            state.workspace.activities.isEmpty() -> "아직 활동이 없어요.\n사진이나 글로 일정을 등록하면 활동이 만들어져요."
            status == ActivityStatus.ACTIVE -> "진행 중인 활동이 없어요."
            else -> "완료한 활동이 없어요."
        }
        listOf(binding.tabActive to ActivityStatus.ACTIVE, binding.tabDone to ActivityStatus.COMPLETED).forEach { (tab, value) ->
            tab.isSelected = status == value
            tab.setTextColor(if (tab.isSelected) Color.rgb(120, 179, 220) else Color.GRAY)
        }
    }

    /** 이름과 분류만 받아 빈 활동을 만든다. 일정과 자료는 상세 화면에서 채운다 */
    private fun askNewActivity() {
        val box = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val name = EditText(requireContext()).apply { hint = "활동 이름"; setSingleLine() }
        box.addView(name)
        var picked = Category.ETC
        val labels = Category.entries.map { it.label }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("새 활동")
            .setView(box)
            .setSingleChoiceItems(labels, picked.ordinal) { _, which -> picked = Category.entries[which] }
            .setNegativeButton("취소", null)
            .setPositiveButton("만들기") { _, _ ->
                val title = name.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(requireContext(), "활동 이름을 입력해 주세요.", Toast.LENGTH_SHORT).show()
                } else {
                    status = ActivityStatus.ACTIVE
                    viewModel.saveActivity(ActivityFolder(title = title, category = picked))
                }
            }
            .show()
    }

    private fun showCategoryChips() {
        binding.categoryChips.removeAllViews()
        val names = listOf("전체") + Category.entries.map { it.label }
        names.forEachIndexed { index, label ->
            val selected = (category?.ordinal?.plus(1) ?: 0) == index
            val chip = TextView(requireContext()).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(18), 0, dp(18), 0)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#777777"))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(Color.parseColor(if (selected) "#78B3DC" else "#F3F5F7"))
                }
                setOnClickListener {
                    category = if (index == 0) null else Category.entries[index - 1]
                    showCategoryChips()
                    lastState?.let(::render)
                }
            }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32))
            params.setMargins(dp(4), 0, dp(4), 0)
            binding.categoryChips.addView(chip, params)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private class CardAdapter(private val onClick: (ActivitySummary) -> Unit) : RecyclerView.Adapter<CardAdapter.Holder>() {
        private var cards: List<ActivitySummary> = emptyList()
        private var state: WorkspaceState? = null

        fun submit(list: List<ActivitySummary>, state: WorkspaceState) {
            cards = list
            this.state = state
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemActivityBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = cards.size
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(cards[position])

        inner class Holder(private val b: ItemActivityBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(card: ActivitySummary) {
                val activity = card.activity
                val density = b.root.resources.displayMetrics.density
                b.textTitle.text = activity.title
                b.textMeta.text = "${activity.category.label} · 일정 ${card.eventCount}개 · 자료 ${card.sourceCount}개"

                val next = card.nextEvent
                b.textNext.text = if (next?.startAt != null) "${next.title} · ${next.rangeText()}" else "다음 일정 없음"
                val dday = if (activity.status == ActivityStatus.ACTIVE) next?.dday() else null
                b.textDday.visibility = if (dday == null || dday.days < 0) View.GONE else View.VISIBLE
                if (dday != null && dday.days >= 0) {
                    b.textDday.text = ddayText(dday)
                    b.textDday.setTextColor(ddayColor(dday))
                }

                // 썸네일: 이 활동 자료 중 사진이 있으면 그 사진, 없으면 분류 색에 첫 글자
                val image = state?.workspace?.sources?.firstOrNull { it.activityId == activity.id && !it.imageUri.isNullOrBlank() }?.imageUri
                b.thumbBox.background = GradientDrawable().apply {
                    cornerRadius = 12f * density
                    setColor(activity.category.pastel())
                }
                b.thumbBox.clipToOutline = true
                b.textThumb.text = activity.title.take(1)
                b.imageThumb.visibility = if (image != null) View.VISIBLE else View.GONE
                if (image != null) b.imageThumb.setImageURI(Uri.parse(image))
                b.root.setOnClickListener { onClick(card) }
            }
        }
    }
}
