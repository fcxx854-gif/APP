package com.yemenchat.wasl

import android.content.Context

object WaslPrefs {
    private const val PREF_NAME = "wasl_apk_prefs"
    private const val KEY_UID = "uid"
    private const val KEY_TOKEN = "token"
    private const val KEY_DB_URL = "db_url"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_BG_NOTIF = "bg_notifications_enabled"
    private const val KEY_FOREGROUND = "webview_foreground"
    private const val KEY_PENDING_CALL = "pending_call_json"
    private const val KEY_BATTERY_ASKED = "battery_prompt_asked"

    const val DEFAULT_DB_URL = "https://yemenchat-ec7d3-default-rtdb.firebaseio.com"
    const val WEB_APP_URL = "https://yemenchat-v2.web.app"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun saveSession(ctx: Context, uid: String, token: String, dbUrl: String, displayName: String) {
        val cleanUrl = dbUrl.trim().trimEnd('/').ifEmpty { DEFAULT_DB_URL }
        prefs(ctx).edit()
            .putString(KEY_UID, uid.trim())
            .putString(KEY_TOKEN, token.trim())
            .putString(KEY_DB_URL, cleanUrl)
            .putString(KEY_DISPLAY_NAME, displayName.trim())
            .apply()
    }

    fun getUid(ctx: Context): String = prefs(ctx).getString(KEY_UID, "") ?: ""
    fun getToken(ctx: Context): String = prefs(ctx).getString(KEY_TOKEN, "") ?: ""
    fun getDbUrl(ctx: Context): String =
        (prefs(ctx).getString(KEY_DB_URL, DEFAULT_DB_URL) ?: DEFAULT_DB_URL).trimEnd('/')

    fun isBgNotifEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_BG_NOTIF, true)
    fun setBgNotifEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_BG_NOTIF, enabled).apply()
    }

    fun isForeground(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_FOREGROUND, false)
    fun setForeground(ctx: Context, fg: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_FOREGROUND, fg).apply()
    }

    fun savePendingCall(ctx: Context, json: String?) {
        prefs(ctx).edit().putString(KEY_PENDING_CALL, json).apply()
    }

    fun popPendingCall(ctx: Context): String? {
        val v = prefs(ctx).getString(KEY_PENDING_CALL, null)
        if (v != null) prefs(ctx).edit().remove(KEY_PENDING_CALL).apply()
        return v
    }

    fun wasBatteryAsked(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_BATTERY_ASKED, false)
    fun markBatteryAsked(ctx: Context) {
        prefs(ctx).edit().putBoolean(KEY_BATTERY_ASKED, true).apply()
    }
}
