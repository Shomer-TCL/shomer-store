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

/** Number entry for the developer PIN. OK (or the keypad's Enter) submits; Back cancels. */
class PinDialog(context: Context, private val heading: String, private val onPin: (String) -> Unit) :
    Dialog(context, R.style.StoreDialog) {

    private lateinit var field: EditText

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8f, context.resources.displayMetrics).toInt()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(context).apply {
            text = heading
            setTextColor(context.getColor(R.color.fg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        })
        field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(context.getColor(R.color.fg))
            setSingleLine()
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        root.addView(field)
        root.addView(TextView(context).apply {
            text = "OK: done   Back: cancel"
            setTextColor(context.getColor(R.color.dim))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        setContentView(root)
        field.requestFocus()
    }

    private fun submit() {
        val pin = field.text.toString()
        if (pin.length < 4) {
            field.error = "At least 4 digits"
            return
        }
        dismiss()
        onPin(pin)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (DpadKeys.isOk(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_UP) submit()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
