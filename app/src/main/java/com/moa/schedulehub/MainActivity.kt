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

            v.setPadding(
                bars.left,
                bars.top,
                bars.right,
                0
            )

            val d = resources.displayMetrics.density
            binding.bottomNav.setPadding(
                0,
                (4 * d).toInt(),
                0,
                bars.bottom + (6 * d).toInt()
            )

            (binding.fabAdd.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin =
                bars.bottom + (16 * d).toInt()
            binding.fabAdd.requestLayout()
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

        binding.fabAdd.setOnClickListener {
            showSourceAddSheet(manualAsActivityForm = binding.pager.currentItem == 2)
        }

        binding.btnSearch.setOnClickListener {
            val key = if (binding.pager.currentItem == 1) "scheduleSearch" else "activitySearch"
            supportFragmentManager.setFragmentResult(key, Bundle())
        }
    }

    private fun highlight(position: Int) {

        binding.btnSearch.visibility =
            if (position == 1 || position == 2) View.VISIBLE else View.INVISIBLE

        binding.fabAdd.visibility = View.VISIBLE

        binding.titleRow.visibility = View.VISIBLE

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
