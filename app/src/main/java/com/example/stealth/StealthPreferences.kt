package com.example.stealth

import android.content.Context
import android.content.SharedPreferences

class StealthPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("eviddex_stealth_prefs", Context.MODE_PRIVATE)

    var isStealthModeEnabled: Boolean
        get() = prefs.getBoolean("stealth_mode_enabled", false)
        set(value) = prefs.edit().putBoolean("stealth_mode_enabled", value).apply()

    var isBiometricEnabled: Boolean
        get() = prefs.getBoolean("biometric_enabled", false)
        set(value) = prefs.edit().putBoolean("biometric_enabled", value).apply()
    var custodianName: String
        get() = prefs.getString("custodian_name", "") ?: ""
        set(value) = prefs.edit().putString("custodian_name", value).apply()
    var jurisdiction: String
        get() = prefs.getString("jurisdiction", "") ?: ""
        set(value) = prefs.edit().putString("jurisdiction", value).apply()

    var serverUrl: String
        get() = prefs.getString("cloud_ai_server_url", DEFAULT_SERVER_URL)
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_SERVER_URL
        set(value) {
            val normalized = value.trim().trimEnd('/').ifEmpty { DEFAULT_SERVER_URL }
            prefs.edit().putString("cloud_ai_server_url", normalized).apply()
        }

    companion object {
        const val DEFAULT_SERVER_URL = "https://ais-pre-yoa6hjvemsu4jwmg6quty6-833779127510.us-east1.run.app"
    }
}

