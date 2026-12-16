package com.droidlink.remote.service

import android.content.Context
import android.os.Build
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.network.SignalingClient
import com.droidlink.remote.security.PinGenerator
import com.droidlink.remote.security.SecurePrefs
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class SavedDevice(val name: String, val pin: String, val brokerUrl: String = "")

object SavedDevices {
    private const val PREFS = "droidlink"
    private const val KEY_DEVICES = "saved_devices"
    private const val KEY_TARGET_PIN = "target_pin"
    private const val KEY_APP_LOCK = "app_lock_pin"
    private const val KEY_CALL_PROTECT = "call_protect"
    private const val KEY_ROLE = "saved_role"
    private const val KEY_BROKER_URL = "broker_url"
    private const val KEY_AUTO_BROKER = "auto_broker_failover"
    private const val KEY_AUTO_CONNECT = "auto_connect_target"
    private const val KEY_WALLPAPER = "wallpaper_id"
    private const val KEY_ACCENT = "accent_id"
    private const val KEY_SESSION_APPROVAL = "session_approval"
    private const val KEY_BIOMETRIC = "biometric_lock"
    private const val KEY_ACCOUNT_EMAIL = "account_email"
    private const val KEY_ACCOUNT_PASSWORD = "account_password"
    private const val KEY_SERVER_ID = "server_id"
    private const val KEY_SERVER_NAME = "server_name"
    private const val KEY_SERVER_ALIASES = "server_aliases_json"
    private const val KEY_HIDDEN_SERVERS = "hidden_server_ids_json"

    // Gizle / Gizlilik ayarları
    private const val KEY_LAUNCHER_MODE = "stealth_launcher_mode"
    private const val KEY_HIDE_RECENTS = "stealth_hide_recents"
    private const val KEY_SECURE_SCREEN = "stealth_secure_screen"
    private const val KEY_STEALTH_NOTIF = "stealth_notification"
    private const val KEY_HIDE_PIN_ON_SCREEN = "stealth_hide_pin"

    fun getSavedRole(ctx: Context): String =
        if (BuildConfig.APP_ROLE == "server") "target" else "controller"

    fun setSavedRole(ctx: Context, role: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ROLE, getSavedRole(ctx)).apply()
    }

    fun getBrokerUrl(ctx: Context): String {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BROKER_URL, SignalingClient.DEFAULT_BROKER)
            ?.trim().orEmpty()
        if (raw.isEmpty() || raw.contains("mosquitto", ignoreCase = true) || raw.startsWith("ssl://")) {
            return SignalingClient.DEFAULT_BROKER
        }
        return raw
    }

    fun setBrokerUrl(ctx: Context, url: String) {
        val clean = url.trim().ifEmpty { SignalingClient.DEFAULT_BROKER }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BROKER_URL, clean).apply()
    }

    fun isAutoBrokerEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_BROKER, true)

    fun setAutoBrokerEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_BROKER, enabled).apply()
    }

    fun getWallpaperId(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_WALLPAPER, 0)

    fun setWallpaperId(ctx: Context, id: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_WALLPAPER, id).apply()
    }

    fun getAccentId(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_ACCENT, 0)

    fun setAccentId(ctx: Context, id: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_ACCENT, id).apply()
    }

    fun isAutoConnectEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_CONNECT, true)

    fun setAutoConnectEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()
    }

    fun isCallProtectEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CALL_PROTECT, true)

    fun setCallProtectEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CALL_PROTECT, enabled).apply()
    }

    fun isSessionApprovalRequired(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SESSION_APPROVAL, false)

    fun setSessionApprovalRequired(ctx: Context, required: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SESSION_APPROVAL, required).apply()
    }

    fun isBiometricEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_BIOMETRIC, false)

    fun setBiometricEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
    }

    fun getLauncherMode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAUNCHER_MODE, LauncherMode.DEFAULT.id)
            ?: LauncherMode.DEFAULT.id

    fun setLauncherMode(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAUNCHER_MODE, mode).apply()
    }

    fun isHideFromRecents(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HIDE_RECENTS, false)

    fun setHideFromRecents(ctx: Context, hide: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDE_RECENTS, hide).apply()
    }

    fun isSecureScreen(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SECURE_SCREEN, false)

    fun setSecureScreen(ctx: Context, secure: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SECURE_SCREEN, secure).apply()
    }

    fun isStealthNotification(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_STEALTH_NOTIF, false)

    fun setStealthNotification(ctx: Context, stealth: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_STEALTH_NOTIF, stealth).apply()
    }

    fun isHidePinOnScreen(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HIDE_PIN_ON_SCREEN, false)

    fun setHidePinOnScreen(ctx: Context, hide: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDE_PIN_ON_SCREEN, hide).apply()
    }

    fun getTurnUrl(ctx: Context): String =
        SecurePrefs.getString(ctx, "turn_url")?.trim().orEmpty()

    fun setTurnUrl(ctx: Context, url: String) {
        SecurePrefs.putString(ctx, "turn_url", url.trim().ifEmpty { null })
    }

    fun getTurnUser(ctx: Context): String =
        SecurePrefs.getString(ctx, "turn_user")?.trim().orEmpty()

    fun setTurnUser(ctx: Context, user: String) {
        SecurePrefs.putString(ctx, "turn_user", user.trim().ifEmpty { null })
    }

    fun getTurnPass(ctx: Context): String =
        SecurePrefs.getString(ctx, "turn_pass")?.trim().orEmpty()

    fun setTurnPass(ctx: Context, pass: String) {
        SecurePrefs.putString(ctx, "turn_pass", pass.trim().ifEmpty { null })
    }

    fun getAppLockPin(ctx: Context): String? =
        SecurePrefs.getString(ctx, KEY_APP_LOCK)?.takeIf { it.length >= 4 }

    fun setAppLockPin(ctx: Context, pin: String?) {
        if (pin.isNullOrBlank()) SecurePrefs.putString(ctx, KEY_APP_LOCK, null)
        else SecurePrefs.putString(ctx, KEY_APP_LOCK, pin.trim())
    }

    fun getAccountEmail(ctx: Context): String =
        SecurePrefs.getString(ctx, KEY_ACCOUNT_EMAIL)?.trim()?.lowercase(Locale.ROOT).orEmpty()

    fun setAccountEmail(ctx: Context, email: String?) {
        val clean = email?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
        SecurePrefs.putString(ctx, KEY_ACCOUNT_EMAIL, clean)
    }

    fun getAccountPassword(ctx: Context): String =
        SecurePrefs.getString(ctx, KEY_ACCOUNT_PASSWORD)?.trim().orEmpty()

    fun setAccountPassword(ctx: Context, password: String?) {
        val clean = password?.trim()?.ifEmpty { null }
        SecurePrefs.putString(ctx, KEY_ACCOUNT_PASSWORD, clean)
    }

    fun getOrCreateServerId(ctx: Context): String {
        val existing = SecurePrefs.getString(ctx, KEY_SERVER_ID)?.trim()
        if (!existing.isNullOrEmpty() && existing.length >= 8) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(12)
        SecurePrefs.putString(ctx, KEY_SERVER_ID, created)
        return created
    }

    fun getServerName(ctx: Context): String {
        val saved = SecurePrefs.getString(ctx, KEY_SERVER_NAME)?.trim()
        if (!saved.isNullOrEmpty()) return saved
        return Build.MODEL?.trim()?.ifEmpty { null } ?: "Android Server"
    }

    fun setServerName(ctx: Context, name: String) {
        val clean = name.trim().ifEmpty { Build.MODEL?.trim()?.ifEmpty { null } ?: "Android Server" }
        SecurePrefs.putString(ctx, KEY_SERVER_NAME, clean)
    }

    fun getOrCreateTargetPin(ctx: Context): String {
        val existing = SecurePrefs.getString(ctx, KEY_TARGET_PIN)?.trim()
        if (!existing.isNullOrEmpty() && existing.length >= 8) return existing
        val created = PinGenerator.generateComplexPin()
        SecurePrefs.putString(ctx, KEY_TARGET_PIN, created)
        return created
    }

    fun regenerateTargetPin(ctx: Context): String {
        val created = PinGenerator.generateComplexPin()
        SecurePrefs.putString(ctx, KEY_TARGET_PIN, created)
        return created
    }

    fun list(ctx: Context): List<SavedDevice> {
        val raw = SecurePrefs.getString(ctx, KEY_DEVICES) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    val pin = o.optString("pin").trim()
                    val broker = o.optString("brokerUrl", "").trim()
                    if (name.isNotEmpty() && pin.length >= 8) add(SavedDevice(name, pin, broker))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, name: String, pin: String, brokerUrl: String = ""): List<SavedDevice> {
        val cleanName = name.trim().ifEmpty { "Cihaz" }
        val cleanPin = pin.trim()
        val cleanBroker = brokerUrl.trim()
        val updated = list(ctx).filterNot { it.pin == cleanPin }.toMutableList()
        updated.add(0, SavedDevice(cleanName, cleanPin, cleanBroker))
        persist(ctx, updated.take(20))
        return list(ctx)
    }

    fun updateBrokerForPin(ctx: Context, pin: String, brokerUrl: String): List<SavedDevice> {
        val cleanPin = pin.filter { !it.isWhitespace() }
        val cleanBroker = brokerUrl.trim()
        if (cleanBroker.isEmpty()) return list(ctx)
        val current = list(ctx)
        var changed = false
        val updated = current.map { dev ->
            if (dev.pin.filter { !it.isWhitespace() } == cleanPin && dev.brokerUrl != cleanBroker) {
                changed = true
                dev.copy(brokerUrl = cleanBroker)
            } else {
                dev
            }
        }
        if (changed) persist(ctx, updated)
        return updated
    }

    fun remove(ctx: Context, pin: String): List<SavedDevice> {
        val updated = list(ctx).filterNot { it.pin == pin }
        persist(ctx, updated)
        return list(ctx)
    }

    fun getServerAliases(ctx: Context): Map<String, String> {
        val raw = SecurePrefs.getString(ctx, KEY_SERVER_ALIASES) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) put(k, v)
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun setServerAlias(ctx: Context, serverId: String, alias: String) {
        val id = serverId.trim()
        if (id.isEmpty()) return
        val map = getServerAliases(ctx).toMutableMap()
        val clean = alias.trim()
        if (clean.isEmpty()) map.remove(id) else map[id] = clean
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        SecurePrefs.putString(ctx, KEY_SERVER_ALIASES, obj.toString())
    }

    fun getHiddenServerIds(ctx: Context): Set<String> {
        val raw = SecurePrefs.getString(ctx, KEY_HIDDEN_SERVERS) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun addHiddenServerId(ctx: Context, serverId: String) {
        val id = serverId.trim()
        if (id.isEmpty()) return
        val set = getHiddenServerIds(ctx).toMutableSet()
        set.add(id)
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        SecurePrefs.putString(ctx, KEY_HIDDEN_SERVERS, arr.toString())
    }

    fun removeHiddenServerId(ctx: Context, serverId: String) {
        val id = serverId.trim()
        if (id.isEmpty()) return
        val set = getHiddenServerIds(ctx).toMutableSet()
        if (set.remove(id)) {
            val arr = JSONArray()
            set.forEach { arr.put(it) }
            SecurePrefs.putString(ctx, KEY_HIDDEN_SERVERS, arr.toString())
        }
    }

    private fun persist(ctx: Context, items: List<SavedDevice>) {
        val arr = JSONArray()
        items.forEach { d ->
            arr.put(
                JSONObject()
                    .put("name", d.name)
                    .put("pin", d.pin)
                    .put("brokerUrl", d.brokerUrl)
            )
        }
        SecurePrefs.putString(ctx, KEY_DEVICES, arr.toString())
    }
}
