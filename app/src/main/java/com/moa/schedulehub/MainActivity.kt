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
import com.moa.schedulehub.databinding.ActivityMainBinding

/**
 * 하단바를 가진 메인 화면. 수업 때처럼 Activity 하나에 Fragment를 바꿔 끼운다.
 * 일정(목록)·캘린더가 탭이고, 하단바는 탭을 바꿔도 그대로 있다.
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

        binding.navSchedule.setOnClickListener { show(ScheduleListFragment()) }
        binding.navCalendar.setOnClickListener { show(CalendarFragment()) }
        binding.navActivity.setOnClickListener {
            Toast.makeText(this, "활동 화면 연결 전입니다.", Toast.LENGTH_SHORT).show()
        }
        binding.navMy.setOnClickListener { startActivity(Intent(this, AiSettingsActivity::class.java)) }

        if (savedInstanceState == null) show(ScheduleListFragment())
        else highlight(supportFragmentManager.findFragmentById(R.id.container))
    }

    private fun show(fragment: Fragment) {
        val current = supportFragmentManager.findFragmentById(R.id.container)
        if (current != null && current::class == fragment::class) return
        supportFragmentManager.beginTransaction()
            .replace(R.id.container, fragment)
            .commit()
        highlight(fragment)
    }

    /** 지금 보이는 탭만 파란색으로 */
    private fun highlight(fragment: Fragment?) {
        val on = android.graphics.Color.rgb(120, 179, 220)
        val off = android.graphics.Color.parseColor("#777777")
        mapOf<TextView, Boolean>(
            binding.navSchedule to (fragment is ScheduleListFragment),
            binding.navCalendar to (fragment is CalendarFragment),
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
