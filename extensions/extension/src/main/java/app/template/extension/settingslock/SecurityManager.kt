package app.morphe.settingslock

import android.content.Context

/**
 * Single entry point for everything outside this package. Part 2+ features
 * (Fake Crash, Hidden Gesture, Intruder Mode, Biometric, recovery keys, ...)
 * should call only this object — never PinStore, SessionManager, or
 * TamperDetector directly.
 *
 * Today this is a thin wrapper with no logic of its own beyond composing
 * SecurityState. That's the point: when a new auth method is added later,
 * it changes inside this file and PinStore/SessionManager, while every
 * caller elsewhere in the app stays untouched.
 *
 * This also resolves the earlier "should PinResult move out of PinStore"
 * question from Document 1: it doesn't need to. Nothing outside this
 * package touches PinStore directly anymore, so PinResult staying nested
 * there as an internal detail behind this facade is fine.
 */
object SecurityManager {

    fun state(context: Context): SecurityState {
        if (TamperDetector.isTampered(context)) return SecurityState.Tampered
        val remaining = PinStore.lockoutRemaining(context) // single read, not isLocked() + this
        return if (remaining > 0) SecurityState.Locked(remaining) else SecurityState.Ready
    }

    fun verifyPin(context: Context, pin: String): PinStore.PinResult =
        PinStore.verifyPin(context, pin)

    fun isUnlocked(context: Context): Boolean =
        SessionManager.isAuthenticated(context)

    fun startSession(context: Context) =
        SessionManager.startSession(context)

    fun clearSession(context: Context) =
        SessionManager.clearSession(context)
}
