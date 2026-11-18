package com.moa.schedulehub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.moa.schedulehub.databinding.ActivityMainBinding

/**
 * 하단바를 가진 메인 화면. 수업 때처럼 Activity 하나에 Fragment를 바꿔 끼운다.
 * 캘린더·일정(목록)이 탭이고, 하단바는 탭을 바꿔도 그대로 있다.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // 아래쪽 시스템 바 높이는 하단바가 흰 배경으로 채운다(여백이 떠 보이지 않게)
            v.setPadding(bars.left, bars.top, bars.right, 0)
            binding.bottomNav.setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, bars.bottom)
            binding.bottomNav.updateLayoutParams { height = (64 * resources.displayMetrics.density).toInt() + bars.bottom }
            insets
        }

        requestNotificationPermission()

        // 수업 때 한 ViewPager2 + FragmentStateAdapter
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
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = highlight(position)
        })
        // 좌우 밀기는 캘린더 안에서 월/일 이동에 쓰므로 탭 이동은 하단 버튼으로만, 슬라이드 애니메이션은 유지
        binding.pager.isUserInputEnabled = false
        // 엔터를 누르면 안쪽 RecyclerView로 포커스가 가며 화면 전체가 회색으로 덮여 보이는 것을 막는다
        binding.pager.getChildAt(0)?.defaultFocusHighlightEnabled = false
        if (savedInstanceState == null) binding.pager.setCurrentItem(1, false)

        binding.navCalendar.setOnClickListener { binding.pager.currentItem = 0 }
        binding.navSchedule.setOnClickListener { binding.pager.currentItem = 1 }
        binding.navActivity.setOnClickListener { binding.pager.currentItem = 2 }
        binding.navMy.setOnClickListener { binding.pager.currentItem = 3 }
    }

    /** 지금 보이는 탭만 파란색으로 (0 = 캘린더, 1 = 일정, 2 = 활동, 3 = 마이페이지) */
    private fun highlight(position: Int) {
        val on = android.graphics.Color.rgb(120, 179, 220)
        val off = android.graphics.Color.parseColor("#777777")
        mapOf<TextView, Boolean>(
            binding.navCalendar to (position == 0),
            binding.navSchedule to (position == 1),
            binding.navActivity to (position == 2),
            binding.navMy to (position == 3),
        ).forEach { (tab, selected) ->
            tab.setTextColor(if (selected) on else off)
            tab.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(if (selected) on else off)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }
    }
}
