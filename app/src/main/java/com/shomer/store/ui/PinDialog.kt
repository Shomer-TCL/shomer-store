package com.shomer.store.ui

import android.app.Dialog
import android.content.Context
import android.text.InputType
import android.util.TypedValue
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.OkHoldTracker

/** Number entry for the developer PIN. OK (or the keypad's Enter) submits; Back cancels. */
class PinDialog(context: Context, private val heading: String, private val onPin: (String) -> Unit) :
    Dialog(context, R.style.StoreDialog) {

    private lateinit var field: EditText
    private val submitPress = OkHoldTracker()
    private var submitted = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val d = { v: Float -> Ui.dp(context, v) }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16f), d(14f), d(16f), d(12f))
        }
        root.addView(Ui.text(context, 15f, R.color.fg, bold = true).apply { text = heading })
        field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(context.getColor(R.color.fg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            letterSpacing = 0.3f
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = d(10f).toFloat()
                setColor(context.getColor(R.color.bg))
                setStroke(d(2f), context.getColor(R.color.accent))
            }
            setPadding(d(8f), d(8f), d(8f), d(8f))
            setSingleLine()
            setOnEditorActionListener { _, action, event ->
                if (event == null && action == EditorInfo.IME_ACTION_DONE) {
                    submit()
                    true
                } else false
            }
        }
        root.addView(field, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = d(10f); bottomMargin = d(8f) })
        root.addView(Ui.text(context, 12f, R.color.dim).apply { text = "OK done · Back cancel" })
        setContentView(root)
        window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        field.requestFocus()
    }

    private fun submit() {
        if (!isShowing || submitted) return
        val pin = field.text.toString()
        if (pin.length < 4) {
            field.error = "At least 4 digits"
            return
        }
        submitted = true
        submitPress.cancel()
        dismiss()
        onPin(pin)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) submitPress.cancel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (DpadKeys.isOk(event.keyCode)) {
            return submitPress.onOkKey(event, onClick = ::submit, onHold = null)
        }
        return super.dispatchKeyEvent(event)
    }
}
