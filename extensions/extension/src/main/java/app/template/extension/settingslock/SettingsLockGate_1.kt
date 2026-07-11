package app.morphe.settingslock

import androidx.fragment.app.FragmentActivity

/**
 * Single call site for gating an action behind the PIN. Rebuilt against the
 * *current* PinEntryDialog API (newInstance() + Fragment Result API) — an
 * earlier version of this file used the two-arg PinEntryDialog(mode,
 * onSuccess) constructor, which was removed when PinEntryDialog was
 * refactored to survive rotation / process death.
 *
 * NOTE: this is reconstructed from a snippet, not diffed against your actual
 * current file — I still don't have that. If it's diverged further than
 * this, paste it and I'll re-diff against the real thing instead of this
 * best guess.
 */
object SettingsLockGate {
    fun requestAccess(activity: FragmentActivity, onUnlocked: () -> Unit) {
        if (SecurityManager.isUnlocked(activity)) {
            onUnlocked()
            return
        }

        val mode = if (PinStore.isPinSet(activity)) {
            PinEntryDialog.Mode.ENTER
        } else {
            PinEntryDialog.Mode.CREATE
        }
        val tag = if (mode == PinEntryDialog.Mode.CREATE) "pin_setup" else "pin_entry"

        // Registered per call, closing over this call's onUnlocked. Safe for
        // this dialog's actual usage pattern (one modal PIN prompt at a time,
        // setCancelable(false)) — not built to juggle multiple concurrent
        // pending unlock requests under the same REQUEST_KEY.
        activity.supportFragmentManager.setFragmentResultListener(
            PinEntryDialog.REQUEST_KEY, activity
        ) { _, _ -> onUnlocked() }

        PinEntryDialog.newInstance(mode).show(activity.supportFragmentManager, tag)
    }
}
