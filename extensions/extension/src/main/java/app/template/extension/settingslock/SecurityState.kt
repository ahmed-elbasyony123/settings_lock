package app.morphe.settingslock

/**
 * The system's current security posture, independent of any single PIN
 * attempt. Deliberately separate from PinStore.PinResult:
 *  - PinResult answers "what just happened with this attempt".
 *  - SecurityState answers "what's true right now, without making an attempt".
 *
 * Part 2 features that need to check state before acting — Fake Crash,
 * Hidden Gesture, Intruder Mode — read this instead of calling
 * PinStore.isLocked() / isTampered() individually.
 */
sealed class SecurityState {
    object Ready : SecurityState()
    data class Locked(val remainingMs: Long) : SecurityState()
    object Tampered : SecurityState()
}
