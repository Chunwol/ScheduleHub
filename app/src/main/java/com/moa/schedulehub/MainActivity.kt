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

/*
* 하단바를 가진 메인 화면. 수업 때처럼 Activity 하나에 Fragment를 바꿔 끼운다.
* 캘린더·일정(목록)이 탭이고, 하단바는 탭을 바꿔도 그대로 있다
*/


/*
 * 12.뷰컨테이너.pdf - Fragment, ViewPager2
 * [기능] 메인 Activity에서 4개의 화면을 관리
 * 0: 캘린더
 * 1: 일정
 * 2: 활동
 * 3: 마이페이지
 *
 * 하단 네비게이션은 모든 화면에서 유지 한다.
 */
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

            // 메인 화면의 왼쪽, 위쪽, 오른쪽 여백 설정
            v.setPadding(
                bars.left,
                bars.top,
                bars.right,
                0
            )

            // 아래쪽 시스템 바 높이는 하단바가 흰 배경으로 채운다(여백이 떠 보이지 않게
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

            // 전체 페이지는 4개 상단의 import문 아래 설명 참고
            override fun getItemCount() = 4

            // position에 따라 표시할 Fragment 결정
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
        // ViewPager2의 사용자 스와이프 비활성화 (false: 손가락으로 좌우로 밀어도 탭 변경 x)
        binding.pager.isUserInputEnabled = false
        binding.pager.getChildAt(0)?.defaultFocusHighlightEnabled = false

        if (savedInstanceState == null) {
            binding.pager.setCurrentItem(1, false)
        }

        // 캘린더 탭
        binding.navCalendar.setOnClickListener {
            binding.pager.currentItem = 0
        }

        // 일정 탭
        binding.navSchedule.setOnClickListener {
            binding.pager.currentItem = 1
        }

        // 활동 탭
        binding.navActivity.setOnClickListener {
            binding.pager.currentItem = 2
        }

        // 마이페이지 탭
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

    /** 마이페이지 설정 버튼: AI 설정, 홈 화면 위젯 추가 */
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

    /** 위젯을 고르면 런처가 "추가할까요?" 를 묻는다. 지원하지 않는 런처면 안내만 한다 */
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

        // 공통 상단바는 모든 탭에서 표시
        binding.titleRow.visibility = View.VISIBLE

        // 마이페이지에서만 설정 버튼 표시
        binding.btnSettings.visibility =
            if (position == 3) View.VISIBLE else View.GONE

        /*
         * on: 선택된 탭의 파란색
         * off: 선택되지 않은 탭의 회색
         */
        val on = android.graphics.Color.rgb(120, 179, 220)
        val off = android.graphics.Color.parseColor("#777777")
        // 캘린더 탭 글자 색상
        binding.navCalendar.setTextColor(
            if (position == 0) on else off
        )
        // 일정 탭 글자 색상
        binding.navSchedule.setTextColor(
            if (position == 1) on else off
        )
        // 활동 탭 글자 색상
        binding.navActivity.setTextColor(
            if (position == 2) on else off
        )
        // 마이페이지 탭 글자 색상
        binding.navMy.setTextColor(
            if (position == 3) on else off
        )

        // 캘린더 탭 아이콘 색상
        binding.navCalendar.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 0) on else off
            )

        // 일정 탭 아이콘 색상
        binding.navSchedule.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 1) on else off
            )

        // 활동 탭 아이콘 색상
        binding.navActivity.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (position == 2) on else off
            )

        // 마이페이지 탭 아이콘 색상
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
