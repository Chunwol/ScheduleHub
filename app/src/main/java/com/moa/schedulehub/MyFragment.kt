package com.moa.schedulehub

import android.app.DatePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.moa.schedulehub.widget.MonthWidgetProvider
import com.moa.schedulehub.widget.NextEventWidgetProvider
import com.moa.schedulehub.widget.QuickAddWidgetProvider
import com.moa.schedulehub.widget.UpcomingWidgetProvider
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.MonthStats
import com.moa.schedulehub.core.model.monthStats
import com.moa.schedulehub.databinding.FragmentMyBinding
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.time.YearMonth

class MyFragment : Fragment() {
    private var _binding: FragmentMyBinding? = null
    private val binding get() = _binding!!
    private val viewModel by lazy {
        ViewModelProvider(
            requireActivity(),
            WorkspaceFactory(requireActivity().application)
        )[WorkspaceViewModel::class.java]
    }

    private lateinit var donutView: DonutView
    private var month = YearMonth.now()
    private val activeColor = Color.parseColor("#A5E3D2")
    private val endedColor = Color.parseColor("#D99E98")
    private val completedColor = Color.parseColor("#A2BBDD")
    private val upcomingColor = Color.parseColor("#F5EDB4")

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMyBinding.inflate(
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

        donutView = DonutView(requireContext())

        binding.layoutChart.addView(
            donutView,
            0,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setLegendColors()
        binding.rowAiSettings.setOnClickListener { startActivity(Intent(requireContext(), AiSettingsActivity::class.java)) }
        binding.rowWidget.setOnClickListener { askWidget() }

        binding.btnMonth.setOnClickListener {
            selectMonth()
        }
        // 설정 버튼은 MainActivity의 공통 상단바에서 처리

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(
                Lifecycle.State.STARTED
            ) {
                viewModel.state.collect { state ->
                    val stats = state.workspace.monthStats(
                        month,
                        state.now
                    )
                    showStats(stats)
                }
            }
        }
    }

    private fun selectMonth() {
        DatePickerDialog(
            requireContext(),
            { _, year, selectedMonth, _ ->
                month = YearMonth.of(
                    year,
                    selectedMonth + 1
                )

                val state = viewModel.state.value

                showStats(
                    state.workspace.monthStats(
                        month,
                        state.now
                    )
                )
            },
            month.year,
            month.monthValue - 1,
            1
        ).show()
    }

    private fun showStats(stats: MonthStats) {

        binding.btnMonth.text =
            "${month.year}년 ${month.monthValue}월 ▼"

        binding.textTotal.text =
            "전체\n${stats.total}개"

        val active = stats.phases[EventPhase.ONGOING] ?: 0
        val ended = stats.phases[EventPhase.ENDED] ?: 0
        val completed = stats.phases[EventPhase.DONE] ?: 0
        val upcoming = stats.phases[EventPhase.UPCOMING] ?: 0

        binding.textActive.text = "진행 중\n$active"
        binding.textDeadline.text = "종료\n$ended"
        binding.textCompleted.text = "완료\n$completed"
        binding.textUpcoming.text = "예정\n$upcoming"

        donutView.setData(
            listOf(active, ended, completed, upcoming)
        )

        binding.textLegendActive.text =
            "진행 중 $active (${percent(active, stats.total)}%)"

        binding.textLegendDeadline.text =
            "종료 $ended (${percent(ended, stats.total)}%)"

        binding.textLegendCompleted.text =
            "완료 $completed (${percent(completed, stats.total)}%)"

        binding.textLegendUpcoming.text =
            "예정 $upcoming (${percent(upcoming, stats.total)}%)"

        showCategories(stats)
    }

    private fun percent(count: Int, total: Int): Int {
        return if (total == 0) {
            0
        } else {
            count * 100 / total
        }
    }

    private fun setLegendColors() {
        setLegendDot(binding.textLegendActive, activeColor)
        setLegendDot(binding.textLegendDeadline, endedColor)
        setLegendDot(binding.textLegendCompleted, completedColor)
        setLegendDot(binding.textLegendUpcoming, upcomingColor)
    }

    private fun setLegendDot(textView: TextView, color: Int) {
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(dp(12), dp(12))
        }

        dot.setBounds(0, 0, dp(12), dp(12))

        textView.setCompoundDrawables(dot, null, null, null)

        textView.compoundDrawablePadding = dp(8)
    }

    private fun showCategories(stats: MonthStats) {
        binding.layoutCategories.removeAllViews()

        Category.entries.forEach { category ->
            val count = stats.categories[category] ?: 0
            val value = percent(count, stats.total)

            addCategory(category, value)
        }
    }

    // 카테고리별 이미지 연결 유지
    private fun categoryImage(category: Category): Int {
        val name = when (category.label) {
            "공모전"->  "cat_idea"
            "대회" -> "cat_contest"
            "특강" -> "cat_lecture"
            "취업" -> "cat_job"
            "동아리" -> "cat_club"
            "학교생활" -> "cat_school"
            "대외활동" -> "cat_outside"
            "IT·기술" -> "cat_it"
            "디자인" -> "cat_design"
            "아이디어·기획" -> "cat_idea"
            "마케팅" -> "cat_marketing"
            "영상·콘텐츠" -> "cat_video"
            "논문·학술" -> "cat_paper"
            else -> "cat_other"
        }

        return resources.getIdentifier(
            name,
            "drawable",
            requireContext().packageName
        )
    }

    private fun addCategory(
        category: Category,
        percent: Int
    ) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            )
        }

        // 카테고리 이미지
        val icon = ImageView(requireContext()).apply {
            val imageId = categoryImage(category)

            if (imageId != 0) {
                setImageResource(imageId)
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }

            scaleType = ImageView.ScaleType.FIT_CENTER

            layoutParams = LinearLayout.LayoutParams(
                dp(28),
                dp(28)
            ).apply {
                marginEnd = dp(8)
            }
        }

        val name = TextView(requireContext()).apply {
            text = category.label
            textSize = 12f
            setTextColor(Color.DKGRAY)
            maxLines = 1

            layoutParams = LinearLayout.LayoutParams(
                dp(86),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val progress = ProgressBar(
            requireContext(),
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            this.progress = percent

            progressTintList = ColorStateList.valueOf(
                category.pastel()
            )

            layoutParams = LinearLayout.LayoutParams(0, dp(12), 1f)
        }

        val value = TextView(requireContext()).apply {
            text = "$percent%"
            textSize = 12f
            gravity = Gravity.END
            setTextColor(Color.GRAY)

            layoutParams = LinearLayout.LayoutParams(
                dp(48),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        row.addView(icon)
        row.addView(name)
        row.addView(progress)
        row.addView(value)

        binding.layoutCategories.addView(row)
    }

    private fun dp(value: Int): Int {
        return (
                value * resources.displayMetrics.density
                ).toInt()
    }

    override fun onDestroyView() {
        binding.layoutChart.removeView(donutView)
        _binding = null
        super.onDestroyView()
    }

    /** 위젯을 고르면 런처가 "추가할까요?" 를 묻는다. 지원하지 않는 런처면 안내만 한다 */
    private fun askWidget() {
        val ctx = requireContext()
        val manager = AppWidgetManager.getInstance(ctx)
        if (!manager.isRequestPinAppWidgetSupported) {
            Toast.makeText(ctx, "홈 화면을 길게 눌러 위젯 목록에서 '일정모아'를 골라 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val options = listOf(
            "다가오는 일정 (4×3)" to UpcomingWidgetProvider::class.java,
            "다음 일정 (2×2)" to NextEventWidgetProvider::class.java,
            "이번 달 달력 (4×4)" to MonthWidgetProvider::class.java,
            "일정 추가 바 (4×1)" to QuickAddWidgetProvider::class.java,
        )
        AlertDialog.Builder(ctx)
            .setTitle("홈 화면에 추가")
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                manager.requestPinAppWidget(ComponentName(ctx, options[which].second), null, null)
            }
            .setNegativeButton("닫기", null)
            .show()
    }
}
