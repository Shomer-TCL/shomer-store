package com.shomer.store.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.OkHoldTracker

/**
 * Rows built in code (no touch UI). The focused row paints its own highlight (pattern 4);
 * OK clicks on key-up and a held OK runs the row's hold action (patterns 1 and 2).
 */
class RowAdapter(private val context: Context) : RecyclerView.Adapter<RowAdapter.Holder>() {

    private var rows: List<Row> = emptyList()
    private val ok = OkHoldTracker()

    fun submit(newRows: List<Row>) {
        rows = newRows
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(build(parent))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        holder.title.text = row.title
        holder.subtitle.text = row.subtitle ?: ""
        holder.subtitle.visibility = if (row.subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        holder.badge.text = row.badge ?: ""
        holder.badge.visibility = if (row.badge.isNullOrEmpty()) View.GONE else View.VISIBLE
        if (row.icon != null) {
            holder.icon.setImageDrawable(row.icon)
            holder.icon.visibility = View.VISIBLE
        } else {
            holder.icon.setImageDrawable(null)
            holder.icon.visibility = View.GONE
        }
        holder.itemView.setOnKeyListener { _, _, event ->
            if (!DpadKeys.isOk(event.keyCode)) return@setOnKeyListener false
            val current = rows.getOrNull(holder.bindingAdapterPosition) ?: return@setOnKeyListener true
            ok.onOkKey(
                event,
                onClick = { current.onClick?.invoke() },
                onHold = current.onHold?.let { hold -> { hold(); true } },
            )
        }
        paint(holder, holder.itemView.isFocused)
    }

    private fun paint(holder: Holder, focused: Boolean) {
        val bg = if (focused) context.getColor(R.color.accent) else Color.TRANSPARENT
        val fg = if (focused) context.getColor(R.color.accent_fg) else context.getColor(R.color.fg)
        val dim = if (focused) context.getColor(R.color.accent_fg) else context.getColor(R.color.dim)
        holder.itemView.setBackgroundColor(bg)
        holder.title.setTextColor(fg)
        holder.subtitle.setTextColor(dim)
        holder.badge.setTextColor(if (focused) fg else context.getColor(R.color.warn))
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun build(parent: ViewGroup): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            minimumHeight = dp(40)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val icon = ImageView(context).apply {
            id = R.id.row_icon
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(6) }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(context).apply {
            id = R.id.row_title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = TextView(context).apply {
            id = R.id.row_subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val badge = TextView(context).apply {
            id = R.id.row_badge
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(4) }
        }
        texts.addView(title)
        texts.addView(subtitle)
        root.addView(icon)
        root.addView(texts)
        root.addView(badge)
        return root
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.row_icon)
        val title: TextView = view.findViewById(R.id.row_title)
        val subtitle: TextView = view.findViewById(R.id.row_subtitle)
        val badge: TextView = view.findViewById(R.id.row_badge)

        init {
            view.setOnFocusChangeListener { _, has -> paint(this, has) }
        }
    }
}
