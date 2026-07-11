package app.morphe.settingslock

import android.content.Context

object SessionManager {

    private const val KEY_SESSION_EXPIRE = "session_expire"

    fun startSession(context: Context) {
        PinStore.preferences(context).edit()
            .putLong(KEY_SESSION_EXPIRE, System.currentTimeMillis() + SecurityConfig.GRACE_PERIOD_MS)
            .apply()
    }

    fun clearSession(context: Context) {
        PinStore.preferences(context).edit()
            .remove(KEY_SESSION_EXPIRE)
            .apply()
    }

    fun isAuthenticated(context: Context): Boolean {
        val expire = PinStore.preferences(context).getLong(KEY_SESSION_EXPIRE, 0L)
        return System.currentTimeMillis() < expire
    }

    fun remainingSession(context: Context): Long {
        val expire = PinStore.preferences(context).getLong(KEY_SESSION_EXPIRE, 0L)
        return (expire - System.currentTimeMillis()).coerceAtLeast(0L)
    }
}
