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
 * state: a blue ring and a lighter fill. OK clicks on key-up and a held OK runs the row's
 * hold action. [compact] is for dialogs (smaller cards). [onFocused] gets the focused position.
 */
class RowAdapter(
    private val context: Context,
    private val compact: Boolean = false,
    private val onFocused: ((Int) -> Unit)? = null,
) : RecyclerView.Adapter<RowAdapter.Holder>() {

    private var rows: List<Row> = emptyList()

    fun submit(newRows: List<Row>) {
        rows = newRows
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    /** Change only one exact live app card's presentation; an in-flight OK still targets that card. */
    fun updateProgress(position: Int, row: Row) {
        if (position !in rows.indices) return
        rows = rows.toMutableList().also { it[position] = row }
        notifyItemChanged(position, PAYLOAD)
    }

    fun rowAt(position: Int): Row? = rows.getOrNull(position)

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(build(Row.Kind.values()[viewType]), Row.Kind.values()[viewType])

    override fun getItemViewType(position: Int): Int = rows[position].kind.ordinal

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD }) {
            // Only MainActivity updates a known unchanged app identity here. Full list/identity
            // changes still cancel held keys in the full bind below.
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
        paint(holder, holder.itemView.isFocused)
    }

    private fun bindText(holder: Holder, row: Row) {
        holder.title.text = row.title
        holder.title.visibility = if (row.title.isEmpty()) View.GONE else View.VISIBLE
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

    private fun paint(holder: Holder, focused: Boolean) {
        val fill = when (holder.kind) {
            Row.Kind.BUTTON -> R.color.accent
            Row.Kind.NOTICE -> R.color.bg
            else -> R.color.surface
        }
        // A message with nothing to do on OK is not a button, so it shows no ring.
        val ring = focused && (holder.kind != Row.Kind.NOTICE || rows.getOrNull(holder.bindingAdapterPosition)?.onClick != null)
        holder.itemView.background = when {
            holder.kind == Row.Kind.BUTTON && focused -> Ui.focusedButton(context)
            // The page's own colour, with no edge around it.
            holder.kind == Row.Kind.NOTICE && !ring -> Ui.card(context, false, fill).apply { setStroke(0, 0) }
            else -> Ui.card(context, ring, fill)
        }
        val (title, subtitle) = when (holder.kind) {
            Row.Kind.BUTTON -> R.color.accent_fg to R.color.accent_fg
            Row.Kind.TEXT -> R.color.dim to R.color.fg
            else -> R.color.fg to R.color.dim
        }
        holder.title.setTextColor(Look.color(context, if (ring && holder.kind != Row.Kind.BUTTON) R.color.focus_fg else title))
        holder.subtitle.setTextColor(Look.color(context, if (ring && holder.kind != Row.Kind.BUTTON) R.color.focus_fg else subtitle))
    }

    /** A card kept aside while the look changed is coloured again when it comes back. */
    override fun onViewAttachedToWindow(holder: Holder) = holder.repaint()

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

    private fun build(kind: Row.Kind): View {
        val d = { v: Float -> Ui.dp(context, v) }
        val centred = kind == Row.Kind.NOTICE || kind == Row.Kind.BUTTON
        val root = CardView(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(d(8f), d(2f), d(8f), d(2f)) }
            minimumHeight = d(when {
                kind == Row.Kind.NOTICE -> 150f
                compact || centred -> 38f
                kind == Row.Kind.TEXT -> 0f
                else -> 50f
            })
            setPadding(d(8f), d(6f), d(8f), d(6f))
            isFocusable = true
            defaultFocusHighlightEnabled = false
            isFocusableInTouchMode = true
        }
        val icon = ImageView(context).apply {
            id = R.id.row_icon
            val s = d(if (compact) 26f else 36f)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = d(9f) }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        // The texts' colours follow the focus: see paint.
        val title = Ui.text(context, if (kind == Row.Kind.TEXT) 12f else 15f, R.color.fg, bold = true).apply {
            setTag(R.id.paint, null)
            id = R.id.row_title
            maxLines = if (kind == Row.Kind.NORMAL && !compact) 1 else 3
            ellipsize = TextUtils.TruncateAt.END
            if (centred) gravity = Gravity.CENTER
        }
        val subtitle = Ui.text(context, if (kind == Row.Kind.TEXT) 13f else 12f, R.color.fg).apply {
            setTag(R.id.paint, null)
            id = R.id.row_subtitle
            maxLines = when { kind == Row.Kind.TEXT -> 7; kind == Row.Kind.NOTICE -> 6; compact -> 4; else -> 2 }
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, d(if (kind == Row.Kind.NORMAL) 2f else 4f), 0, 0)
            if (kind == Row.Kind.TEXT || kind == Row.Kind.NOTICE) setLineSpacing(d(2f).toFloat(), 1f)
            if (centred) gravity = Gravity.CENTER
        }
        val progress = Ui.bar(context).apply {
            id = R.id.row_progress
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(4f)).apply { topMargin = d(5f) }
            visibility = View.GONE
        }
        val badge = Ui.text(context, 11f, R.color.fg, bold = true).apply {
            id = R.id.row_badge
            setPadding(d(7f), d(2f), d(7f), d(3f))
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

    inner class Holder(view: View, val kind: Row.Kind) : RecyclerView.ViewHolder(view) {
        val ok = OkHoldTracker()
        val icon: ImageView = view.findViewById(R.id.row_icon)
        val title: TextView = view.findViewById(R.id.row_title)
        val subtitle: TextView = view.findViewById(R.id.row_subtitle)
        val badge: TextView = view.findViewById(R.id.row_badge)
        val progress: ProgressBar = view.findViewById(R.id.row_progress)

        fun repaint() {
            paint(this, itemView.isFocused)
            if (!badge.text.isNullOrEmpty()) Ui.paintChip(badge)
            Ui.paintBar(progress)
        }

        init {
            val again: () -> Unit = ::repaint
            view.setTag(R.id.paint, again)
            (view as CardView).cancelPress = ok::cancel
            view.setOnFocusChangeListener { _, has ->
                if (!has) ok.cancel()
                paint(this, has)
                if (has && bindingAdapterPosition >= 0) onFocused?.invoke(bindingAdapterPosition)
            }
        }
    }

    private companion object { val PAYLOAD = Any() }
}
