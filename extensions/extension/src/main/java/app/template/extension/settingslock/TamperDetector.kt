package app.morphe.settingslock

import android.content.Context
import android.util.Log

object TamperDetector {

    fun isTampered(context: Context): Boolean {
        return try {
            val prefs = PinStore.preferences(context)
            val hash = prefs.getString(PinStore.KEY_PIN_HASH, null)
            val salt = prefs.getString(PinStore.KEY_SALT, null)

            // Exactly one missing (not both), or either present-but-blank,
            // means something touched the store directly instead of going
            // through PinStore — setPin() never writes an empty hash or salt.
            (hash == null) != (salt == null) || hash?.isBlank() == true || salt?.isBlank() == true
        } catch (e: Exception) {
            // Kept broad and fail-closed on purpose: this function is a
            // security boundary, not ordinary business logic. An unexpected
            // exception here should read as "assume tampering", not crash
            // past the check or silently allow access.
            if (BuildConfig.DEBUG) {
                Log.e("TamperDetector", "isTampered() threw unexpectedly", e)
            }
            true // couldn't even open/decrypt the store — treat as tampered
        }
    }
}
