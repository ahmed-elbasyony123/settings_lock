package app.morphe.settingslock

import android.app.Dialog
import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import app.morphe.R
import kotlinx.coroutines.launch

/**
 * Shown via newInstance(mode) — never construct this directly. Mode lives in
 * Fragment arguments and the result goes through the Fragment Result API,
 * both of which survive rotation and process death. The previous
 * constructor-captured onSuccess lambda didn't: this class needs a working
 * no-arg constructor for FragmentManager to recreate it via reflection, and
 * a captured lambda can't be reconstructed that way.
 *
 * Host usage:
 *   PinEntryDialog.newInstance(Mode.ENTER).show(fragmentManager, "pin_entry")
 *   fragmentManager.setFragmentResultListener(PinEntryDialog.REQUEST_KEY, viewLifecycleOwner) { _, _ ->
 *       // PIN accepted — no payload needed, the host already knows which mode it requested
 *   }
 */
class PinEntryDialog : DialogFragment() {

    enum class Mode { ENTER, CREATE }

    companion object {
        const val REQUEST_KEY = "pin_entry_result"
        private const val ARG_MODE = "mode"

        fun newInstance(mode: Mode): PinEntryDialog = PinEntryDialog().apply {
            arguments = Bundle().apply { putString(ARG_MODE, mode.name) }
        }
    }

    private val mode: Mode by lazy {
        Mode.valueOf(requireArguments().getString(ARG_MODE) ?: Mode.ENTER.name)
    }

    private var countDown: CountDownTimer? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_pin_entry, null)
        val input = view.findViewById<EditText>(R.id.pin_input)
        val confirmInput = view.findViewById<EditText>(R.id.pin_confirm_input)
        val errorText = view.findViewById<TextView>(R.id.pin_error)

        confirmInput.visibility = if (mode == Mode.CREATE) View.VISIBLE else View.GONE

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(if (mode == Mode.CREATE) "Set a PIN" else "Enter PIN")
            .setView(view)
            .setCancelable(false)
            .setPositiveButton(if (mode == Mode.CREATE) "Save" else "Unlock", null)
            .setNegativeButton("Cancel") { d, _ -> d.dismiss() }
            .create()

        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

            // Re-checked every time the dialog appears — first open, reopen
            // after cancel, and recreation after rotation all hit this,
            // since the lockout timestamp lives in PinStore, not in the Fragment.
            if (mode == Mode.ENTER && PinStore.isLocked(requireContext())) {
                applyLockout(dialog, input, positiveButton, errorText)
            }

            positiveButton.setOnClickListener {
                val pin = input.text.toString()

                if (pin.length != SecurityConfig.PIN_LENGTH || !pin.all(Char::isDigit)) {
                    showError(view, errorText, "Enter a ${SecurityConfig.PIN_LENGTH}-digit PIN")
                    return@setOnClickListener
                }

                when (mode) {
                    Mode.CREATE -> {
                        val confirm = confirmInput.text.toString()
                        if (pin != confirm) {
                            showError(view, errorText, "PINs don't match")
                            return@setOnClickListener
                        }
                        positiveButton.isEnabled = false // guard against double-tap while hashing
                        lifecycleScope.launch {
                            PinStore.setPin(requireContext(), pin)
                            HapticManager.success(requireContext())
                            dialog.dismiss()
                            setFragmentResult(REQUEST_KEY, Bundle())
                        }
                    }
                    Mode.ENTER -> {
                        positiveButton.isEnabled = false
                        lifecycleScope.launch {
                            handleEntryAttempt(pin, dialog, input, positiveButton, errorText, view)
                        }
                    }
                }
            }
        }

        return dialog
    }

    private suspend fun handleEntryAttempt(
        pin: String,
        dialog: AlertDialog,
        input: EditText,
        button: Button,
        errorText: TextView,
        rootView: View
    ) {
        when (PinStore.verifyPin(requireContext(), pin)) {
            PinStore.PinResult.SUCCESS -> {
                HapticManager.success(requireContext())
                dialog.dismiss()
                setFragmentResult(REQUEST_KEY, Bundle())
            }
            PinStore.PinResult.WRONG_PIN -> {
                HapticManager.error(requireContext())
                input.text.clear()
                if (PinStore.isLocked(requireContext())) {
                    applyLockout(dialog, input, button, errorText)
                } else {
                    button.isEnabled = true // re-enable after the disable-while-hashing guard above
                    val left = PinStore.remainingAttempts(requireContext())
                    showError(
                        rootView, errorText,
                        if (left <= 0) "Incorrect PIN — next attempt locks the dialog"
                        else "Incorrect PIN — $left attempt${if (left == 1) "" else "s"} left"
                    )
                }
            }
            PinStore.PinResult.LOCKED -> {
                HapticManager.lockout(requireContext())
                applyLockout(dialog, input, button, errorText)
            }
            PinStore.PinResult.TAMPERED -> {
                HapticManager.error(requireContext())
                dialog.dismiss()
                AlertDialog.Builder(requireContext())
                    .setTitle("Security Warning")
                    .setMessage("Possible tampering detected. Your PIN has been cleared for safety — you'll need to set a new one.")
                    .setCancelable(false)
                    .setPositiveButton("OK") { d, _ ->
                        // clearPin(), not resetSecurity() — resetSecurity() only
                        // wipes attempt/lockout counters, leaving the corrupted
                        // hash/salt pair that actually caused isTampered() to
                        // trip in place. That meant the very next unlock attempt
                        // hit TAMPERED again immediately, forever, with this
                        // dialog as the only thing the user could ever reach.
                        // clearPin() forces a real fresh PIN setup instead.
                        PinStore.clearPin(requireContext())
                        d.dismiss()
                    }
                    .show()
            }
        }
    }

    /** Disables input and runs a live countdown while a lockout is active. */
    private fun applyLockout(dialog: AlertDialog, input: EditText, button: Button, errorText: TextView) {
        val remaining = PinStore.lockoutRemaining(requireContext())
        countDown?.cancel()

        if (remaining <= 0) {
            input.isEnabled = true
            button.isEnabled = true
            return
        }

        input.isEnabled = false
        button.isEnabled = false
        input.text.clear()

        countDown = object : CountDownTimer(remaining, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val totalSeconds = (millisUntilFinished / 1000) + 1
                val m = totalSeconds / 60
                val s = totalSeconds % 60
                errorText.text = if (m > 0) "Locked. Try again in %dm %02ds".format(m, s)
                                  else "Locked. Try again in ${s}s"
                errorText.visibility = View.VISIBLE
            }

            override fun onFinish() {
                input.isEnabled = true
                input.requestFocus() // isEnabled = false drops focus and doesn't restore it
                button.isEnabled = true
                errorText.visibility = View.GONE
                HapticManager.unlock(requireContext())
            }
        }.also { it.start() }
    }

    private fun showError(view: View, errorText: TextView, msg: String) {
        errorText.text = msg
        errorText.visibility = View.VISIBLE
        view.startAnimation(AnimationUtils.loadAnimation(requireContext(), R.anim.shake))
    }

    override fun onDestroyView() {
        countDown?.cancel()
        countDown = null
        super.onDestroyView()
    }
}
