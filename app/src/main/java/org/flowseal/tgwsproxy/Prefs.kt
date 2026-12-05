package org.flowseal.tgwsproxy

import android.content.Context
import java.security.SecureRandom

object Prefs {
    // Keep this Android port's values isolated from preferences created by earlier builds.
    const val FILE = "tgwsproxy_android"
    const val RUNNING = "running"
    const val STARTING = "starting"
    const val LOGS = "logs"
    const val DEFAULT_DC = "2:149.154.167.220,4:149.154.167.220"

    fun defaults(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun int(context: Context, key: String, fallback: Int): Int =
        when (val value = defaults(context).all[key]) {
            is Int -> value
            is Long -> value.toInt()
            is String -> value.toIntOrNull() ?: fallback
            else -> fallback
        }

    fun boolean(context: Context, key: String, fallback: Boolean): Boolean =
        runCatching { defaults(context).all[key] as? Boolean }.getOrNull() ?: fallback

    fun string(context: Context, key: String, fallback: String): String =
        runCatching { defaults(context).all[key] as? String }.getOrNull() ?: fallback

    fun ensureSecret(context: Context): String {
        val prefs = defaults(context)
        val current = string(context, "secret", "")
        if (current.matches(Regex("[0-9a-fA-F]{32}"))) return current.lowercase()
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val created = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("secret", created).apply()
        return created
    }

    fun ensureMobileDefaults(context: Context) {
        val prefs = defaults(context)
        val edit = prefs.edit()
        if (!prefs.contains("verbose")) edit.putBoolean("verbose", true)
        if (!prefs.contains("disable_secure")) edit.putBoolean("disable_secure", true)
        edit.apply()
    }
}
