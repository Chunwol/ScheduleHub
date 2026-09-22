package com.moa.schedulehub

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.moa.schedulehub.core.reminder.ReminderContract
import com.moa.schedulehub.databinding.ActivityMainBinding

/** 빌드/실행 확인용 진입점. 팀에서 작성한 XML 화면과 내비게이션으로 교체한다. */
class MainActivity : Activity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        showLaunchTarget(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showLaunchTarget(intent)
    }

    private fun showLaunchTarget(intent: Intent) {
        val eventId = intent.getLongExtra(ReminderContract.EXTRA_EVENT_ID, 0)
        binding.status.text = if (intent.action == ReminderContract.ACTION_OPEN_EVENT && eventId > 0) {
            getString(R.string.open_event_placeholder, eventId)
        } else getString(R.string.starter_status)
    }
}
