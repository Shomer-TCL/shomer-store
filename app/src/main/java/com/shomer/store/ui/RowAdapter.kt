package com.shomer.store.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.OkHoldTracker

/**
 * Rows built in code as rounded cards (no touch UI). The focused card paints its own
 * state: accent outline, lighter fill, a slight lift (scale). OK clicks on key-up and a
 * held OK runs the row's hold action. [compact] is for dialogs (smaller cards, no icons gap).
 */
class RowAdapter(private val context: Context, private val compact: Boolean = false) :
    RecyclerView.Adapter<RowAdapter.Holder>() {

    private var rows: List<Row> = emptyList()

    fun submit(newRows: List<Row>) {
        rows = newRows
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    /** Change one card in place (keeps focus): used for live progress. */
    fun update(position: Int, row: Row) {
        if (position !in rows.indices) return
        rows = rows.toMutableList().also { it[position] = row }
        notifyItemChanged(position, PAYLOAD)
    }

    fun rowAt(position: Int): Row? = rows.getOrNull(position)

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(build())

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            holder.ok.cancel()
            bindText(holder, rows[position])
        } else onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.ok.cancel()
        val row = rows[position]
        bindText(holder, row)
        if (row.icon != null) {
            holder.icon.setImageDrawable(row.icon)
            holder.icon.visibility = View.VISIBLE
        } else {
            holder.icon.setImageDrawable(null)
            holder.icon.visibility = View.GONE
        }
        holder.itemView.setOnKeyListener { _, _, event ->
            if (!DpadKeys.isOk(event.keyCode)) return@setOnKeyListener false
            val current = rows.getOrNull(holder.bindingAdapterPosition)
            if (current == null) {
                holder.ok.cancel()
                return@setOnKeyListener true
            }
            holder.ok.onOkKey(
                event,
                onClick = { current.onClick?.invoke() },
                onHold = current.onHold?.let { hold -> { hold(); true } },
            )
        }
        paint(holder, holder.itemView.isFocused, animate = false)
    }

    private fun bindText(holder: Holder, row: Row) {
        holder.title.text = row.title
        holder.subtitle.text = row.subtitle ?: ""
        holder.subtitle.visibility = if (row.subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        if (row.badge.isNullOrEmpty()) {
            holder.badge.visibility = View.GONE
        } else {
            Ui.styleChip(holder.badge, row.badge)
            holder.badge.visibility = View.VISIBLE
        }
        val p = row.progress
        if (p == null) {
            holder.progress.visibility = View.GONE
        } else {
            holder.progress.isIndeterminate = p < 0
            if (p >= 0) holder.progress.progress = p.coerceIn(0, 100)
            holder.progress.visibility = View.VISIBLE
        }
    }

    private fun paint(holder: Holder, focused: Boolean, animate: Boolean = true) {
        val v = holder.itemView
        v.background = Ui.card(context, focused, if (compact) 10f else 12f)
        holder.title.setTextColor(context.getColor(R.color.fg))
        holder.subtitle.setTextColor(context.getColor(if (focused) R.color.fg else R.color.dim))
        val scale = if (focused) 1.03f else 1f
        if (animate) v.animate().scaleX(scale).scaleY(scale).setDuration(90).start()
        else { v.scaleX = scale; v.scaleY = scale }
        v.elevation = if (focused) Ui.dp(context, 4f).toFloat() else 0f
    }

    private class CardView(context: Context) : LinearLayout(context) {
        var cancelPress: (() -> Unit)? = null

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus) cancelPress?.invoke()
        }

        override fun onDetachedFromWindow() {
            cancelPress?.invoke()
            super.onDetachedFromWindow()
        }
    }

    private fun build(): View {
        val d = { v: Float -> Ui.dp(context, v) }
        val root = CardView(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(d(8f), d(3f), d(8f), d(3f)) }
            minimumHeight = d(if (compact) 36f else 52f)
            setPadding(d(8f), d(6f), d(8f), d(6f))
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val icon = ImageView(context).apply {
            id = R.id.row_icon
            val s = d(if (compact) 28f else 40f)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = d(8f) }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = Ui.text(context, if (compact) 15f else 16f, R.color.fg, bold = true).apply {
            id = R.id.row_title
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = Ui.text(context, 13f, R.color.dim).apply {
            id = R.id.row_subtitle
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, d(2f), 0, 0)
        }
        val progress = Ui.bar(context).apply {
            id = R.id.row_progress
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(4f)).apply { topMargin = d(4f) }
            visibility = View.GONE
        }
        val badge = Ui.text(context, 11f, R.color.fg, bold = true).apply {
            id = R.id.row_badge
            setPadding(d(8f), d(2f), d(8f), d(3f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = d(6f) }
        }
        texts.addView(title)
        texts.addView(subtitle)
        texts.addView(progress)
        root.addView(icon)
        root.addView(texts)
        root.addView(badge)
        return root
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val ok = OkHoldTracker()
        val icon: ImageView = view.findViewById(R.id.row_icon)
        val title: TextView = view.findViewById(R.id.row_title)
        val subtitle: TextView = view.findViewById(R.id.row_subtitle)
        val badge: TextView = view.findViewById(R.id.row_badge)
        val progress: ProgressBar = view.findViewById(R.id.row_progress)

        init {
            (view as CardView).cancelPress = ok::cancel
            view.setOnFocusChangeListener { _, has ->
                if (!has) ok.cancel()
                paint(this, has)
            }
        }
    }

    private companion object { val PAYLOAD = Any() }
}
