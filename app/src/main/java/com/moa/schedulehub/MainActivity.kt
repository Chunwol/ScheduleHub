package com.moa.schedulehub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.moa.schedulehub.databinding.ActivityMainBinding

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
                WindowInsetsCompat.Type.systemBars()
            )

            // 메인 화면의 왼쪽, 위쪽, 오른쪽 여백 설정
            v.setPadding(
                bars.left,
                bars.top,
                bars.right,
                0
            )

            // 아래쪽 시스템 바 높이는 하단바가 흰 배경으로 채운다(여백이 떠 보이지 않게
            val d = resources.displayMetrics.density
            binding.bottomNav.setPadding(
                0,
                (4 * d).toInt(),
                0,
                bars.bottom + (6 * d).toInt()
            )
            // 추가 버튼은 하단바 안 가운데에 두되 시스템 바(뒤로·홈) 높이만큼 위로 올린다
            (binding.fabAdd.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin =
                bars.bottom + (16 * d).toInt()
            binding.fabAdd.requestLayout()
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

        // 모든 탭 공통 활동 추가 시트. 활동 탭의 직접 입력은 자료 첨부가 되는 활동 등록 화면으로 간다
        binding.fabAdd.setOnClickListener {
            showSourceAddSheet(manualAsActivityForm = binding.pager.currentItem == 2)
        }

        // 상단 검색 버튼: 일정·활동 탭의 검색창을 열고 닫는다
        binding.btnSearch.setOnClickListener {
            val key = if (binding.pager.currentItem == 1) "scheduleSearch" else "activitySearch"
            supportFragmentManager.setFragmentResult(key, Bundle())
        }
    }

    private fun highlight(position: Int) {
        // 상단에는 앱 이름과 (일정·활동 탭에서만) 검색 버튼만 둔다
        binding.btnSearch.visibility =
            if (position == 1 || position == 2) View.VISIBLE else View.INVISIBLE

        // 추가 버튼은 모든 탭에서 보인다(마이페이지에서도 자료 추가 시트)
        binding.fabAdd.visibility = View.VISIBLE

        // 공통 상단바는 모든 탭에서 표시
        binding.titleRow.visibility = View.VISIBLE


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

    // 입력창 바깥을 누르면 키보드를 내리고 포커스를 푼다
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
            val focus = currentFocus
            if (focus is android.widget.EditText) {
                val rect = android.graphics.Rect()
                focus.getGlobalVisibleRect(rect)
                if (!rect.contains(ev.rawX.toInt(), ev.rawY.toInt())) {
                    focus.clearFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                        .hideSoftInputFromWindow(focus.windowToken, 0)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
