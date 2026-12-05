package com.botbuddy.mobile.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * The device token and laptop endpoint, encrypted with an Android Keystore master key.
 * No chat history and no activity cache is ever written here (the product's thin-client,
 * no-local-cache rule). The one addition is the id of the last open chat — an identifier,
 * not content — so a restart reopens the conversation the owner left off in.
 */
class ConnectionStore(context: Context) {

    private val prefs: SharedPreferences = createPrefs(context)

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BASE_URL, value).apply()

    var token: String
        get() = prefs.getString(KEY_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DEVICE_ID, value).apply()

    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DEVICE_NAME, value).apply()

    var lastSessionId: String
        get() = prefs.getString(KEY_LAST_SESSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_SESSION, value).apply()

    /**
     * R3-07 bot switcher: which bot the phone drives (an id, not content — same rule as
     * [lastSessionId]). Empty means "the laptop's first bot", so a single-bot install
     * (today) and any future multi-bot set both resolve without a migration.
     */
    var activeBotId: String
        get() = prefs.getString(KEY_ACTIVE_BOT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACTIVE_BOT, value).apply()

    /**
     * NTF-06: whether the first run has completed successfully since this install — the
     * point at which notifications have proven their worth and the POST_NOTIFICATIONS
     * prompt becomes askable. Set once by the app graph when a `run.finished (completed)`
     * arrives; cleared only by [clear] (unpair), which restores fresh-install behaviour.
     * An id-level fact like [lastSessionId], never message content.
     */
    var firstReplySeen: Boolean
        get() = prefs.getBoolean(KEY_FIRST_REPLY, false)
        set(value) = prefs.edit().putBoolean(KEY_FIRST_REPLY, value).apply()

    /**
     * F-35: the battery-exemption ask now waits for the first completed run (like the
     * notification prompt), with its OWN once-per-install flag — pairing itself never
     * throws a system dialog at the owner.
     */
    var batteryPromptSeen: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_PROMPT, false)
        set(value) = prefs.edit().putBoolean(KEY_BATTERY_PROMPT, value).apply()

    val isPaired: Boolean
        get() = baseUrl.isNotEmpty() && token.isNotEmpty() && deviceId.isNotEmpty()

    /** Drop everything (used when the laptop revokes this device). */
    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_TOKEN = "token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_LAST_SESSION = "last_session_id"
        private const val KEY_ACTIVE_BOT = "active_bot_id"
        private const val KEY_FIRST_REPLY = "first_reply_seen"
        private const val KEY_BATTERY_PROMPT = "battery_prompt_seen"
        private const val FILE = "botbuddy_connection"

        private fun createPrefs(context: Context): SharedPreferences {
            // A corrupted keystore file (e.g. after a device restore) must not brick pairing.
            return try {
                build(context)
            } catch (error: Exception) {
                context.deleteSharedPreferences(FILE)
                build(context)
            }
        }

        private fun build(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
