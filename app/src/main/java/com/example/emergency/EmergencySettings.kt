package com.example.emergency

import android.content.Context
import android.util.Base64
import com.example.security.DeviceCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal class EmergencySettings(context: Context) {
    private val preferences = context.getSharedPreferences("eviddex_emergency", Context.MODE_PRIVATE)
    private val gestureState = MutableStateFlow(
        EmergencyGesture.entries.firstOrNull { it.name == preferences.getString("gesture", null) } ?: EmergencyGesture.OFF
    )
    val gesture = gestureState.asStateFlow()

    fun setGesture(gesture: EmergencyGesture) {
        preferences.edit().putString("gesture", gesture.name).apply()
        gestureState.value = gesture
    }

    fun profile(): EmergencyProfile {
        val encrypted = preferences.getString("profile", null) ?: return EmergencyProfile()
        val bytes = DeviceCipher.decrypt(Base64.decode(encrypted, Base64.NO_WRAP), PROFILE_CONTEXT)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        return EmergencyProfile(json.getString("name"), json.getString("phrase"), json.optString("messageTemplate"))
    }

    fun saveProfile(name: String, phrase: String, messageTemplate: String) {
        val cleanPhrase = phrase.trim()
        require(cleanPhrase.isEmpty() || emergencyWords(cleanPhrase).isNotEmpty()) { "Enter a word or phrase to listen for." }
        val cleanName = name.trim().replace(Regex("\\s+"), " ")
        val bytes = JSONObject().put("name", cleanName.take(120)).put("phrase", cleanPhrase.take(120))
            .put("messageTemplate", messageTemplate.trim().take(MAX_DISPATCHER_MESSAGE_LENGTH)).toString().toByteArray()
        val encrypted = Base64.encodeToString(DeviceCipher.encrypt(bytes, PROFILE_CONTEXT), Base64.NO_WRAP)
        check(preferences.edit().putString("profile", encrypted).commit()) { "Emergency settings could not be saved." }
    }

    private companion object {
        val PROFILE_CONTEXT = "eviddex-emergency-profile-v1".toByteArray(Charsets.UTF_8)
    }
}
