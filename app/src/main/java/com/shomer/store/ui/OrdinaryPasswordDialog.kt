package com.shomer.store.ui

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.shomer.store.R
import com.shomer.store.core.ParentalLock
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.OkHoldTracker

/** One owner-local authentication operation, never retains the typed password after dismissal. */
class OrdinaryPasswordDialog(private val activity: Activity, private val change: Boolean,
    private val done: () -> Unit) : Dialog(activity, R.style.StoreDialog) {
    private val lock = ParentalLock.get(activity)
    private val generation = lock.generation
    private var step = if (generation == null) 1 else 0
    private var first = ""
    private var busy = false
    private val press = OkHoldTracker()
    private val cancelPress = OkHoldTracker()
    private lateinit var heading: TextView
    private lateinit var field: EditText
    private lateinit var note: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val d = { v: Float -> Ui.dp(context, v) }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(12f), d(10f), d(12f), d(8f))
        }
        heading = Ui.text(context, 15f, R.color.fg, bold = true)
        field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setSingleLine(true)
            setTextColor(context.getColor(R.color.fg))
            filters = arrayOf(InputFilter.LengthFilter(ParentalLock.MAX_LENGTH))
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setOnEditorActionListener { _, _, event -> if (event == null) submit(); true }
        }
        note = Ui.text(context, 12f, R.color.dim)
        root.addView(heading)
        root.addView(field)
        root.addView(note)
        root.addView(Ui.text(context, 12f, R.color.dim).apply { text = "OK confirm · Back cancel" })
        setContentView(root)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnDismissListener { first = ""; field.text?.clear(); press.cancel() }
        refresh()
    }

    private fun refresh(problem: String? = null) {
        if (!isShowing && !::field.isInitialized) return
        heading.text = when (step) { 0 -> "Parental controls password"; 1 -> "New password"; else -> "Repeat password" }
        field.text?.clear()
        note.text = problem ?: if (step == 1) "Use 4–32 characters. Keep this password safe." else ""
        field.requestFocus()
    }
    private fun pending(value: Boolean) {
        busy = value
        setCancelable(!value)
        field.isEnabled = !value
    }
    private fun submit() {
        if (busy || !isShowing) return
        val entered = field.text.toString()
        when (step) {
            0 -> {
                if (entered.isEmpty()) return
                pending(true)
                Bg.run(activity, {
                    lock.check(entered, generation)
                }) { result ->
                    if (!isShowing) return@run
                    pending(false)
                    when (result.getOrNull()) {
                        ParentalLock.Answer.RIGHT -> if (change) { step = 1; refresh() } else { dismiss(); done() }
                        ParentalLock.Answer.WRONG -> refresh("Wrong password.")
                        ParentalLock.Answer.WAIT -> refresh("Too many attempts. Please wait before retrying.")
                        else -> refresh("Could not save attempt. Retry.")
                    }
                }
            }
            1 -> if (entered.length < ParentalLock.MIN_LENGTH) refresh("Use at least 4 characters.") else {
                first = entered; step = 2; refresh()
            }
            else -> {
                if (entered != first) { first = ""; step = 1; refresh("Passwords do not match."); return }
                first = ""
                pending(true)
                Bg.run(activity, { lock.set(entered, true, generation) }) { result ->
                    if (!isShowing) return@run
                    pending(false)
                    if (result.getOrDefault(false)) { dismiss(); done() }
                    else { step = 1; refresh("Could not save password. Reopen if it changed.") }
                }
            }
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) { press.cancel(); cancelPress.cancel() }
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (busy) return true
        if (DpadKeys.isOk(event.keyCode) || event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT)
            return press.onOkKey(event, onClick = ::submit, onHold = null)
        if (DpadKeys.isMenu(event.keyCode)) return cancelPress.onOkKey(event, onClick = ::cancel, onHold = null)
        return super.dispatchKeyEvent(event)
    }
}
