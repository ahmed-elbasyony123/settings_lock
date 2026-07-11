package app.morphe.settingslock

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PinStore {

    private const val PREFS_NAME = "morphe_settings_lock"

    // internal (not private) — TamperDetector needs to read these directly.
    internal const val KEY_PIN_HASH = "pin_hash"
    internal const val KEY_SALT = "pin_salt"

    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_LOCKOUT_UNTIL = "lockout_until"

    // Paired with KEY_LOCKOUT_UNTIL so lockoutRemaining() can cross-check
    // wall-clock time against elapsedRealtime() — see that function.
    private const val KEY_LOCKOUT_SET_AT_ELAPSED = "lockout_set_at_elapsed"
    private const val KEY_LOCKOUT_DURATION_MS = "lockout_duration_ms"

    // BOOT_COUNT is an explicit reboot signal (increments once per boot,
    // since API 24) — closes a narrow gap the elapsed-time check alone
    // can't: a lockout set shortly after a boot, then another reboot,
    // checked before enough time has passed to exceed the old small value.
    private const val KEY_LOCKOUT_BOOT_COUNT = "lockout_boot_count"

    enum class PinResult { SUCCESS, WRONG_PIN, LOCKED, TAMPERED }

    // internal (was private "prefs()") — SessionManager and TamperDetector
    // both need to reach the same encrypted store.
    internal fun preferences(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /* ---------- PIN setup ---------- */

    fun isPinSet(context: Context): Boolean =
        preferences(context).contains(KEY_PIN_HASH)

    suspend fun setPin(context: Context, pin: String) = withContext(Dispatchers.Default) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(pin, salt)
        preferences(context).edit()
            .putString(KEY_PIN_HASH, hash)
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .apply()
        recordSuccess(context) // clean slate + starts a grace-period session
    }

    fun clearPin(context: Context) {
        preferences(context).edit().clear().apply()
        SessionManager.clearSession(context)
    }

    /** Wipes lockout/attempt state without touching the PIN itself. Used after a TAMPERED result. */
    fun resetSecurity(context: Context) {
        preferences(context).edit()
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKOUT_UNTIL)
            .remove(KEY_LOCKOUT_SET_AT_ELAPSED)
            .remove(KEY_LOCKOUT_DURATION_MS)
            .remove(KEY_LOCKOUT_BOOT_COUNT)
            .apply()
        SessionManager.clearSession(context)
    }

    /* ---------- Verification ---------- */

    suspend fun verifyPin(context: Context, pin: String): PinResult = withContext(Dispatchers.Default) {
        if (TamperDetector.isTampered(context)) {
            return@withContext PinResult.TAMPERED
        }
        if (isLocked(context)) {
            return@withContext PinResult.LOCKED
        }

        try {
            val prefs = preferences(context)
            val storedHash = prefs.getString(KEY_PIN_HASH, null)
            val storedSalt = prefs.getString(KEY_SALT, null)

            if (storedHash == null && storedSalt == null) {
                return@withContext PinResult.WRONG_PIN // no PIN set yet — not tampering
            }

            val salt = Base64.decode(storedSalt, Base64.NO_WRAP)
            val hash = hashPin(pin, salt)

            if (hash == storedHash) {
                recordSuccess(context)
                PinResult.SUCCESS
            } else {
                recordFailure(context)
                PinResult.WRONG_PIN
            }
        } catch (_: Exception) {
            PinResult.TAMPERED
        }
    }

    /* ---------- Attempts & lockout ---------- */

    fun failedAttempts(context: Context): Int =
        preferences(context).getInt(KEY_FAILED_ATTEMPTS, 0)

    fun remainingAttempts(context: Context): Int =
        (SecurityConfig.FREE_ATTEMPTS - failedAttempts(context)).coerceAtLeast(0)

    fun isLocked(context: Context): Boolean =
        lockoutRemaining(context) > 0

    fun lockoutRemaining(context: Context): Long {
        val prefs = preferences(context)
        val untilWall = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        if (untilWall == 0L) return 0L // no lockout has ever been set

        // Two independent clocks, cross-checked:
        //  - remainingWall: wall-clock deadline. Trivially defeated by
        //    opening Settings and pushing the date forward.
        //  - remainingElapsed: derived from SystemClock.elapsedRealtime(),
        //    which ignores wall-clock changes entirely, but resets to a
        //    small value on device reboot.
        // Trusting whichever reports MORE time left means beating the lock
        // requires both a wall-clock jump *and* surviving a reboot in a
        // coordinated way — not just one or the other. This isn't bulletproof
        // (nothing purely on-device is), but it closes the one-tap "change
        // the date" bypass that would otherwise defeat the entire mechanism.
        val remainingWall = untilWall - System.currentTimeMillis()

        val setAtElapsed = prefs.getLong(KEY_LOCKOUT_SET_AT_ELAPSED, -1L)
        val nowElapsed = SystemClock.elapsedRealtime()

        val storedBootCount = prefs.getInt(KEY_LOCKOUT_BOOT_COUNT, -1)
        val currentBootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        // Explicit signal, not inferred: any change at all means a reboot
        // happened since this lockout was set, full stop — no ordering
        // ambiguity the way comparing two elapsedRealtime() values has.
        val rebooted = storedBootCount < 0 || storedBootCount != currentBootCount

        // elapsedRealtime() only increases within a single boot session, so a
        // stored value greater than "now" is conclusive proof a reboot has
        // happened since — discard it instead of computing a bogus number.
        val remainingElapsed = if (!rebooted && setAtElapsed in 0..nowElapsed) {
            val durationMs = prefs.getLong(KEY_LOCKOUT_DURATION_MS, 0L)
            durationMs - (nowElapsed - setAtElapsed)
        } else {
            Long.MIN_VALUE // missing, or a reboot happened since it was set
        }

        return maxOf(remainingWall, remainingElapsed, 0L)
    }

    private fun recordSuccess(context: Context) {
        preferences(context).edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .remove(KEY_LOCKOUT_UNTIL)
            .remove(KEY_LOCKOUT_SET_AT_ELAPSED)
            .remove(KEY_LOCKOUT_DURATION_MS)
            .remove(KEY_LOCKOUT_BOOT_COUNT)
            .apply()
        SessionManager.startSession(context)
    }

    private fun recordFailure(context: Context) {
        val prefs = preferences(context)
        val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, attempts)

        // ">" (not ">=") so the free-attempt count and the lockout trigger
        // land on different attempts. With ">=" the same attempt that first
        // makes remainingAttempts() report zero *also* sets the lockout in
        // this same call — so by the time the dialog re-checks isLocked(),
        // it's already true, and the "next attempt locks" warning state can
        // never actually be shown to the user.
        if (attempts > SecurityConfig.FREE_ATTEMPTS) {
            // "-1" is required alongside ">" — it's what keeps the first
            // real lockout indexed at LOCKOUT_LEVELS[0]. Without it, the
            // first lockout silently jumps to the second tier.
            val level = (attempts - SecurityConfig.FREE_ATTEMPTS - 1)
                .coerceAtMost(SecurityConfig.LOCKOUT_LEVELS.lastIndex)
            val durationMs = SecurityConfig.LOCKOUT_LEVELS[level]
            val bootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            editor.putLong(KEY_LOCKOUT_UNTIL, System.currentTimeMillis() + durationMs)
                .putLong(KEY_LOCKOUT_SET_AT_ELAPSED, SystemClock.elapsedRealtime())
                .putLong(KEY_LOCKOUT_DURATION_MS, durationMs)
                .putInt(KEY_LOCKOUT_BOOT_COUNT, bootCount)
        }
        editor.apply()
    }

    /* ---------- Hashing ---------- */

    private fun hashPin(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 100_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val hash = factory.generateSecret(spec).encoded
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }
}
