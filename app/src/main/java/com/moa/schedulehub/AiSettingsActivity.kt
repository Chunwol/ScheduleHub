package com.moa.schedulehub

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.moa.schedulehub.databinding.ActivityAiSettingsBinding

/** 로컬/클라우드 선택과 OpenRouter 키·모델을 저장하는 간단한 설정 화면 */
class AiSettingsActivity : AppCompatActivity() {

    // 입력칸 바깥을 누르면 키보드를 내린다
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        hideKeyboardOnOutsideTouch(ev)
        return super.dispatchTouchEvent(ev)
    }
    private lateinit var binding: ActivityAiSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()

        val settings = (application as ScheduleHubApp).aiSettings
        binding.radioCloud.isChecked = settings.cloud
        binding.radioLocal.isChecked = !settings.cloud
        binding.editKey.setText(settings.apiKey)
        binding.editModel.setText(settings.model)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnSave.setOnClickListener {
            val cloud = binding.radioCloud.isChecked
            val key = binding.editKey.text.toString().trim()
            if (cloud && key.isEmpty()) {
                Toast.makeText(this, "클라우드를 쓰려면 API 키를 입력하세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            settings.cloud = cloud
            settings.apiKey = key
            settings.model = binding.editModel.text.toString()
            Toast.makeText(this, "저장했어요.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
