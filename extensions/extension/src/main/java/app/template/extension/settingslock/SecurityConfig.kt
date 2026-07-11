package app.morphe.settingslock

object SecurityConfig {

    /* ---------- PIN ---------- */
    const val PIN_LENGTH = 4

    /* ---------- Session ---------- */
    // How long the settings stay unlocked after a successful PIN entry.
    const val GRACE_PERIOD_MS = 5 * 60 * 1000L // 5 minutes

    /* ---------- Attempts & Lockout ---------- */
    const val FREE_ATTEMPTS = 3 // wrong entries allowed before lockout kicks in

    val LOCKOUT_LEVELS = longArrayOf(
        30_000L,    // 30s
        60_000L,    // 1m
        120_000L,   // 2m
        240_000L,   // 4m
        480_000L,   // 8m
        960_000L,   // 16m
        1_800_000L  // 30m — cap for this and every further failure
    )
}
