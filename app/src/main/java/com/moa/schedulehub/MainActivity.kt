package com.moa.schedulehub

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.moa.schedulehub.databinding.ActivityMainBinding
import com.moa.schedulehub.widget.MonthWidgetProvider
import com.moa.schedulehub.widget.NextEventWidgetProvider
import com.moa.schedulehub.widget.QuickAddWidgetProvider
import com.moa.schedulehub.widget.UpcomingWidgetProvider

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->

            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )

            v.setPadding(
                bars.left,
                bars.top,
                bars.right,
                0
            )

            val topPadding = (12 * resources.displayMetrics.density).toInt()
            binding.bottomNav.setPadding(
                0,
                topPadding,
                0,
                bars.bottom
            )
            val navigationHeight =
                (64 * resources.displayMetrics.density).toInt() + topPadding + bars.bottom
            if (binding.bottomNav.layoutParams.height != navigationHeight) {
                binding.bottomNav.layoutParams = binding.bottomNav.layoutParams.apply {
                    height = navigationHeight
                }
            }
            insets
        }
        requestNotificationPermission()
        binding.pager.adapter = object : FragmentStateAdapter(this) {

            override fun getItemCount() = 4

            override fun createFragment(position: Int): Fragment =
                when (position) {
                    0 -> CalendarFragment()
                    1 -> ScheduleListFragment()
                    2 -> ActivityListFragment()
                    else -> MyFragment()
                }
        }

        binding.pager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {

                override fun onPageSelected(position: Int) {
                    super.onPageSelected(position)
                    highlight(position)
                }
            }
        )

        binding.pager.isUserInputEnabled = false
        binding.pager.getChildAt(0)?.defaultFocusHighlightEnabled = false

        if (savedInstanceState == null) {
            binding.pager.setCurrentItem(1, false)
        }

        binding.navCalendar.setOnClickListener {
            binding.pager.currentItem = 0
        }

        binding.navSchedule.setOnClickListener {
            binding.pager.currentItem = 1
        }

        binding.navActivity.setOnClickListener {
            binding.pager.currentItem = 2
        }

        binding.navMy.setOnClickListener {
            binding.pager.currentItem = 3
        }

        binding.btnAddActivity.setOnClickListener {
            startActivity(
                Intent(this, ActivityAddActivity::class.java)
            )
        }

        binding.btnSettings.setOnClickListener(::showSettingsMenu)

        binding.btnSearch.setOnClickListener {
            supportFragmentManager.setFragmentResult(
                "activitySearch",
                Bundle()
            )
        }
    }

    private fun showSettingsMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "AI 설정")
        menu.menu.add(0, 2, 1, "홈 화면 위젯 추가")
        menu.setOnMenuItemClickListener {
            if (it.itemId == 1) startActivity(Intent(this, AiSettingsActivity::class.java)) else askWidget()
            true
        }
        menu.show()
    }

    private fun askWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported) {
            Toast.makeText(this, "홈 화면을 길게 눌러 위젯 목록에서 '일정모아'를 골라 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val options = listOf(
            "다가오는 일정 (4×3)" to UpcomingWidgetProvider::class.java,
            "다음 일정 (2×2)" to NextEventWidgetProvider::class.java,
            "이번 달 달력 (4×4)" to MonthWidgetProvider::class.java,
            "일정 추가 바 (4×1)" to QuickAddWidgetProvider::class.java,
        )
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("홈 화면에 추가")
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                manager.requestPinAppWidget(ComponentName(this, options[which].second), null, null)
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun highlight(position: Int) {
        binding.btnSearch.visibility =
            if (position == 2) View.VISIBLE else View.GONE

        binding.btnAddActivity.visibility =
            if (position == 2) View.VISIBLE else View.GONE

        binding.titleRow.visibility = View.VISIBLE

        binding.btnSettings.visibility =
            if (position == 3) View.VISIBLE else View.GONE

        val on = android.graphics.Color.rgb(120, 179, 220)
        val off = android.graphics.Color.parseColor("#777777")

        binding.navCalendar.setTextColor(
            if (position == 0) on else off
        )

        binding.navSchedule.setTextColor(
            if (position == 1) on else off
        )

        binding.navActivity.setTextColor(
            if (position == 2) on else off
        )

        binding.navMy.setTextColor(
            if (position == 3) on else off
        )

        binding.navCalendar.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 0) on else off
            )

        binding.navSchedule.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 1) on else off
            )

        binding.navActivity.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 2) on else off
            )

        binding.navMy.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 3) on else off
            )
    }
    private fun requestNotificationPermission() {

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }
    }
}
