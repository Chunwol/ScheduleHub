package com.moa.schedulehub

import android.content.Context
import com.moa.schedulehub.core.llm.OpenRouterEventExtractor

/**
 * AI 인식 방식 설정. 기본은 기기 안 모델(로컬)이고, 사용자가 켜야만 클라우드를 쓴다.
 * 기기 안의 앱 전용 저장소에 두고, 백업은 꺼져 있다(manifest allowBackup=false).
 */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ai_settings", Context.MODE_PRIVATE)

    var cloud: Boolean
        get() = prefs.getBoolean("cloud", false)
        set(value) = prefs.edit().putBoolean("cloud", value).apply()

    var apiKey: String
        get() = prefs.getString("api_key", "").orEmpty()
        set(value) = prefs.edit().putString("api_key", value.trim()).apply()

    var model: String
        get() = prefs.getString("model", OpenRouterEventExtractor.DEFAULT_MODEL).orEmpty()
        set(value) = prefs.edit().putString("model", value.trim()).apply()

    /** 클라우드를 골랐고 키도 있을 때만 클라우드를 쓴다 */
    val useCloud: Boolean get() = cloud && apiKey.isNotBlank()
}
