package com.moa.schedulehub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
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

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            v.setPadding(bars.left, bars.top, bars.right, 0)
            binding.bottomNav.setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, bars.bottom)
            binding.bottomNav.updateLayoutParams { height = (64 * resources.displayMetrics.density).toInt() + bars.bottom }
            insets
        }

        requestNotificationPermission()

        binding.pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount() = 2
            override fun createFragment(position: Int): Fragment =
                if (position == 0) CalendarFragment() else ScheduleListFragment()
        }
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = highlight(position)
        })

        binding.pager.isUserInputEnabled = false

        binding.pager.getChildAt(0)?.defaultFocusHighlightEnabled = false
        if (savedInstanceState == null) binding.pager.setCurrentItem(1, false)

        binding.navCalendar.setOnClickListener { binding.pager.currentItem = 0 }
        binding.navSchedule.setOnClickListener { binding.pager.currentItem = 1 }
        binding.navActivity.setOnClickListener {
            Toast.makeText(this, "활동 화면 연결 전입니다.", Toast.LENGTH_SHORT).show()
        }
        binding.navMy.setOnClickListener { startActivity(Intent(this, AiSettingsActivity::class.java)) }
    }

    private fun highlight(position: Int) {
        val on = android.graphics.Color.rgb(120, 179, 220)
        val off = android.graphics.Color.parseColor("#777777")
        mapOf<TextView, Boolean>(
            binding.navCalendar to (position == 0),
            binding.navSchedule to (position == 1),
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
