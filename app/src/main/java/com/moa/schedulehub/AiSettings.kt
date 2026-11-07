package com.moa.schedulehub

import android.content.Context
import com.moa.schedulehub.core.llm.OpenRouterEventExtractor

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

    val useCloud: Boolean get() = cloud && apiKey.isNotBlank()
}
