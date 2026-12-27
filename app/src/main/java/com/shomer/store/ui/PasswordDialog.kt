package com.shomer.store.ui

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shomer.store.BuildConfig
import com.shomer.store.R
import com.shomer.store.core.ParentalLock
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.MenuKeyPress

/** The one pop-up that asks for, sets and changes the parental controls password, as in Messages. */
class PasswordDialog private constructor(
    private val activity: Activity, private val change: Boolean, private val onCancel: () -> Unit, private val onDone: () -> Unit,
) : Dialog(activity, R.style.StoreDialog) {

    companion object {
        /** Runs [onDone] after the right password, or after a first one was set. */
        fun ask(activity: Activity, onCancel: () -> Unit = {}, onDone: () -> Unit): Dialog? = open(activity, false, onCancel, onDone)

        /** The present password first, then a new one, typed twice. */
        fun change(activity: Activity, onDone: () -> Unit): Dialog? = open(activity, true, {}, onDone)

        private fun open(activity: Activity, change: Boolean, onCancel: () -> Unit, onDone: () -> Unit): Dialog? {
            if (activity.isFinishing || activity.isDestroyed) return null
            return PasswordDialog(activity, change, onCancel, onDone).also { it.show() }
        }
    }

    private enum class Step(val title: String) { CURRENT("Parental controls password"), NEW("New password"), AGAIN("Type it again") }

    /** Digits never show, not even the last one for a moment. */
    private object AllDots : PasswordTransformationMethod() {
        override fun getTransformation(source: CharSequence, view: View): CharSequence = object : CharSequence {
            override val length get() = source.length
            override fun get(index: Int) = '•'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "•".repeat(endIndex - startIndex)
            override fun toString() = "•".repeat(source.length)
        }
    }

    private val lock = ParentalLock.get(activity)
    /** The password this pop-up was opened for. Changed meanwhile elsewhere: nothing typed here counts. */
    private val generation = lock.generation
    private val main = Handler(Looper.getMainLooper())
    private lateinit var title: TextView
    private lateinit var note: TextView
    private lateinit var input: EditText
    private lateinit var keys: TextView
    private lateinit var bar: SoftBar
    private val yesPress = MenuKeyPress()
    private val noPress = MenuKeyPress()
    private val okPress = MenuKeyPress()
    private var step = if (generation != null) Step.CURRENT else Step.NEW
    private var letters = lock.letters
    private var first = ""
    private var busy = false
    private var finished = false
    private var showsWait = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots or recordings of it; only the emulator check's build lets its pictures be looked at.
        if (!BuildConfig.DEBUG) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val d = { v: Float -> Ui.dp(context, v) }
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(10f), 0, 0) }
        fun wide(side: Float = 12f, top: Float = 0f) =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(d(side), d(top), d(side), 0) }
        title = Ui.text(context, 15f, R.color.fg, bold = true)
        note = Ui.text(context, 12.5f, R.color.dim).apply { id = R.id.password_note; setLineSpacing(d(2f).toFloat(), 1f) }
        input = EditText(context).apply {
            id = R.id.password_field
            setSingleLine(true)
            textSize = 17f
            setPadding(d(10f), d(7f), d(10f), d(7f))
            filters = arrayOf(InputFilter.LengthFilter(ParentalLock.MAX_LENGTH))
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            // OK on the keyboard; the OK key itself is handled below.
            setOnEditorActionListener { _, _, event -> if (event == null) submit(); true }
        }
        keys = Ui.text(context, 13f, R.color.fg, bold = true).apply {
            id = R.id.password_keys
            isFocusable = true
            defaultFocusHighlightEnabled = false
            setPadding(d(10f), d(8f), d(10f), d(9f))
        }
        for (view in listOf(input, keys)) {
            view.painted {
                background = Ui.card(context, isFocused, R.color.bg)
                setTextColor(Look.color(context, if (isFocused) R.color.focus_fg else R.color.fg))
                if (this === input) textCursorDrawable?.mutate()?.setTint(Look.color(context, R.color.accent))
            }
            view.setOnFocusChangeListener { v, has ->
                v.background = Ui.card(context, has, R.color.bg)
                (v as TextView).setTextColor(Look.color(context, if (has) R.color.focus_fg else R.color.fg))
            }
        }
        bar = SoftBar(context)
        root.addView(title, wide())
        root.addView(note, wide(top = 6f))
        root.addView(input, wide(top = 8f))
        root.addView(keys, wide(top = 6f))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(30f)).apply { topMargin = d(10f) })
        // A keyboard on the screen leaves little room. Squeezed, the field would get no height at all, and Android
        // takes the focus from a view without a size: what is typed then goes nowhere. So the rows keep their height
        // and scroll instead.
        setContentView(ScrollView(context).apply {
            isFocusable = false
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        Look.paintDialog(this)
        useKeys()
        go(step)
        setOnCancelListener { finished = true; onCancel() }
        activity.registerActivityLifecycleCallbacks(leaving)
        setOnDismissListener { activity.unregisterActivityLifecycleCallbacks(leaving); finished = true; first = ""; main.removeCallbacksAndMessages(null) }
        tick()
    }

    private fun useKeys() {
        input.setText("")
        input.inputType = if (letters) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        // With letters the last one shows for a moment (Android's own way): one key holds several.
        input.transformationMethod = if (letters) PasswordTransformationMethod.getInstance() else AllDots
        keys.text = if (letters) "Use digits" else "Use letters"
    }

    private fun explain(problem: String? = null) {
        note.text = problem ?: when (step) {
            Step.CURRENT -> ""
            Step.NEW -> "At least ${ParentalLock.MIN_LENGTH} digits or letters. If you forget it, it cannot be looked up: only a full reset of the phone removes it."
            Step.AGAIN -> "The same password once more."
        }
        note.painted { setTextColor(Look.color(context, if (problem == null) R.color.dim else R.color.warn)) }
        note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE
        // Another height above the field moves it: back into view.
        input.post { if (input.isFocused) input.requestRectangleOnScreen(Rect(0, 0, input.width, input.height), true) }
    }

    private fun go(next: Step, problem: String? = null) {
        step = next
        title.text = next.title
        input.setText("")
        // Between typing it and repeating it the kind of keys stays the same.
        keys.visibility = if (next == Step.AGAIN) View.GONE else View.VISIBLE
        bar.set("Cancel", "", if (next == Step.NEW || next == Step.CURRENT && change) "Next" else if (next == Step.AGAIN) "Save" else "OK")
        explain(problem)
        input.requestFocus()
    }

    private fun done() {
        finished = true
        dismiss()
        onDone()
    }

    private fun submit() {
        if (busy || finished) return
        val typed = input.text.toString()
        when (step) {
            Step.CURRENT -> {
                if (typed.isEmpty() || lock.waitLeft() > 0) return
                busy = true
                explain("Checking…")
                Bg.run(activity, { lock.check(typed, generation) }) { res ->
                    busy = false
                    if (finished) return@run
                    when (res.getOrNull()) {
                        ParentalLock.Answer.RIGHT -> if (change) go(Step.NEW) else done()
                        ParentalLock.Answer.WRONG, ParentalLock.Answer.WAIT -> go(Step.CURRENT, "Wrong password.")
                        else -> go(Step.CURRENT, "The phone could not save this. Try again.")
                    }
                }
            }
            Step.NEW -> if (typed.length < ParentalLock.MIN_LENGTH) explain("Too short: at least ${ParentalLock.MIN_LENGTH}.") else {
                first = typed
                go(Step.AGAIN)
            }
            Step.AGAIN -> {
                if (typed != first) {
                    first = ""
                    go(Step.NEW, "They were not the same.")
                    return
                }
                busy = true
                explain("Saving…")
                Bg.run(activity, { lock.set(typed, letters, generation) }) { res ->
                    busy = false
                    if (finished) return@run
                    if (res.getOrDefault(false)) done() else go(Step.NEW, "The phone could not save this. Try again.")
                }
            }
        }
    }

    /** Counts a wait down where the hint stands. */
    private fun tick() {
        if (finished) return
        val left = if (step == Step.CURRENT && !busy) lock.waitLeft() else 0
        if (left > 0) {
            val s = (left + 999) / 1000
            explain("Too many wrong tries. Try again in %d:%02d.".format(s / 60, s % 60))
            showsWait = true
        } else if (showsWait) {
            showsWait = false
            if (!busy) explain()
        }
        main.postDelayed(::tick, 500)
    }

    private fun swap() {
        if (busy) return
        letters = !letters
        useKeys()
        input.requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.restartInput(input)
    }

    /** Leaving the screen, or the screen going off, drops the pop-up and what was typed. */
    private val leaving = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(a: Activity) = dismiss()
        override fun onActivityCreated(a: Activity, state: Bundle?) {}
        override fun onActivityStarted(a: Activity) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    private fun press(p: MenuKeyPress, event: KeyEvent, action: () -> Unit): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) p.down(event.keyCode, event.deviceId, event.downTime, event.repeatCount)
        else if (event.action == KeyEvent.ACTION_UP && p.up(event.keyCode, event.deviceId, event.downTime, event.isCanceled)) action()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = when {
        event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT -> press(yesPress, event, ::submit)
        DpadKeys.isMenu(event.keyCode) -> press(noPress, event, ::cancel)
        DpadKeys.isOk(event.keyCode) -> press(okPress, event) { if (currentFocus === keys) swap() else submit() }
        else -> super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) { yesPress.cancel(); noPress.cancel(); okPress.cancel() }
    }
}
