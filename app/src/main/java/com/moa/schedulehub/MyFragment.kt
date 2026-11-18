package com.moa.schedulehub

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.MonthStats
import com.moa.schedulehub.core.model.monthStats
import com.moa.schedulehub.feature.schedule.workspace.WorkspaceViewModel
import com.moa.schedulehub.widget.MonthWidgetProvider
import com.moa.schedulehub.widget.NextEventWidgetProvider
import com.moa.schedulehub.widget.QuickAddWidgetProvider
import com.moa.schedulehub.widget.UpcomingWidgetProvider
import kotlinx.coroutines.launch

/**
 * 마이페이지 탭: 이번 달 일정 통계와 설정 메뉴.
 * 화면이 단순해서 XML 없이 코드로 쌓는다.
 */
class MyFragment : Fragment() {
    private val viewModel by lazy {
        ViewModelProvider(requireActivity(), WorkspaceFactory(requireActivity().application))[WorkspaceViewModel::class.java]
    }
    private lateinit var stats: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        stats = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val page = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
            addView(title("마이페이지", 18f))
            addView(card(stats))
            addView(title("설정", 14f).apply { setPadding(0, dp(20), 0, dp(6)) })
            addView(menu("AI 설정", "기기 안 모델 또는 클라우드(OpenRouter) 선택") { startActivity(Intent(ctx, AiSettingsActivity::class.java)) })
            addView(menu("알림 설정", "일정 시작 전에 알려 주는 시점 관리") { startActivity(Intent(ctx, AlarmSettingsActivity::class.java)) })
            addView(menu("홈 화면 위젯", "다가오는 일정·달력 위젯을 홈 화면에 추가") { askWidget() })
            addView(TextView(ctx).apply {
                text = "자료는 이 기기에 저장돼요."
                setTextColor(Color.parseColor("#9CA3AF"))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, 0)
            })
        }
        return ScrollView(ctx).apply { setBackgroundColor(Color.parseColor("#F9FCFD")); addView(page) }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshTime()
                viewModel.state.collect { bindStats(it.workspace.monthStats(java.time.YearMonth.from(it.now), it.now)) }
            }
        }
    }

    private fun bindStats(s: MonthStats) {
        stats.removeAllViews()
        stats.addView(title("${s.month.monthValue}월 일정  ${s.total}건", 16f))
        if (s.total == 0) {
            stats.addView(note("이번 달에 시작하는 일정이 없어요."))
            return
        }
        val row = LinearLayout(requireContext()).apply { setPadding(0, dp(12), 0, dp(4)) }
        val colors = mapOf(
            EventPhase.UPCOMING to "#78B3DC", EventPhase.ONGOING to "#2196F3",
            EventPhase.ENDED to "#E57373", EventPhase.DONE to "#4CAF50",
        )
        EventPhase.entries.forEach { phase ->
            row.addView(LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(TextView(context).apply {
                    text = (s.phases[phase] ?: 0).toString()
                    textSize = 20f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(colors.getValue(phase)))
                    gravity = Gravity.CENTER
                })
                addView(TextView(context).apply { text = phase.label; textSize = 11f; setTextColor(Color.GRAY); gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        stats.addView(row)
        s.categories.forEach { (category, count) ->
            stats.addView(LinearLayout(requireContext()).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
                addView(TextView(context).apply { text = category.label; textSize = 12f; setTextColor(Color.parseColor("#555555")) },
                    LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(View(context).apply {
                    background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(category.pastel()) }
                }, LinearLayout.LayoutParams(0, dp(8), maxOf(s.ratio(category).toFloat(), 0.04f)))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f - s.ratio(category).toFloat()))
                addView(TextView(context).apply { text = "${count}건"; textSize = 12f; setTextColor(Color.GRAY); setPadding(dp(8), 0, 0, 0) })
            })
        }
    }

    /** 어떤 위젯을 올릴지 고르면 런처가 "추가할까요?" 를 묻는다. 지원하지 않는 런처면 안내만 한다 */
    private fun askWidget() {
        val ctx = requireContext()
        val manager = AppWidgetManager.getInstance(ctx)
        val options = listOf(
            "다가오는 일정 (4×3)" to UpcomingWidgetProvider::class.java,
            "다음 일정 (2×2)" to NextEventWidgetProvider::class.java,
            "이번 달 달력 (4×4)" to MonthWidgetProvider::class.java,
            "일정 추가 바 (4×1)" to QuickAddWidgetProvider::class.java,
        )
        if (!manager.isRequestPinAppWidgetSupported) {
            Toast.makeText(ctx, "홈 화면을 길게 눌러 위젯 목록에서 '일정모아'를 골라 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(ctx)
            .setTitle("홈 화면에 추가")
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                manager.requestPinAppWidget(ComponentName(ctx, options[which].second), null, null)
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun title(text: String, size: Float) = TextView(requireContext()).apply {
        this.text = text
        textSize = size
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(Color.parseColor("#161616"))
    }

    private fun note(text: String) = TextView(requireContext()).apply {
        this.text = text
        textSize = 13f
        setTextColor(Color.parseColor("#9CA3AF"))
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun card(inner: View) = LinearLayout(requireContext()).apply {
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#E5E5E5"))
        }
        addView(inner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
    }

    private fun menu(name: String, desc: String, onClick: () -> Unit) = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(14), dp(18), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#E5E5E5"))
        }
        addView(TextView(context).apply { text = name; textSize = 15f; setTextColor(Color.parseColor("#222222")); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        addView(TextView(context).apply { text = desc; textSize = 12f; setTextColor(Color.parseColor("#8A8A8A")); setPadding(0, dp(3), 0, 0) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        isClickable = true
        setOnClickListener { onClick() }
    }
}
