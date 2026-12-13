package com.example.wristnote

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

sealed interface NoteListItem {
    val stableKey: String
    data class Header(val text: String) : NoteListItem { override val stableKey get() = "h_$text" }
    data class Row(val note: Note, val isFirstToday: Boolean, val isLastInGroup: Boolean) : NoteListItem {
        override val stableKey get() = "n_${note.id}"
    }
}

fun buildNoteItems(notes: List<Note>): List<NoteListItem> {
    if (notes.isEmpty()) return emptyList()
    val sorted = notes.sortedByDescending { it.updatedAt }
    val grouped = sorted.groupBy { groupHeaderFor(it.updatedAt) }
    val out = ArrayList<NoteListItem>()
    grouped.forEach { (header, list) ->
        out.add(NoteListItem.Header(header))
        list.forEachIndexed { i, n ->
            out.add(NoteListItem.Row(n, header == "今天" && i == 0, i == list.lastIndex))
        }
    }
    return out
}

class NoteListAdapter(
    private val onDelete: (Note) -> Unit,
    private val onEdit: (Note) -> Unit
) : ListAdapter<NoteListItem, RecyclerView.ViewHolder>(DIFF) {

    var openedHolder: RowVH? = null

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ROW = 1
        private val DIFF = object : DiffUtil.ItemCallback<NoteListItem>() {
            override fun areItemsTheSame(a: NoteListItem, b: NoteListItem) = a.stableKey == b.stableKey
            override fun areContentsTheSame(a: NoteListItem, b: NoteListItem) = a == b
        }
    }

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is NoteListItem.Header -> TYPE_HEADER
        is NoteListItem.Row -> TYPE_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) HeaderVH(inflater.inflate(R.layout.item_note_header, parent, false))
        else RowVH(inflater.inflate(R.layout.item_note, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is NoteListItem.Header -> (holder as HeaderVH).bind(item.text)
            is NoteListItem.Row -> (holder as RowVH).bind(item, position)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is RowVH) {
            holder.cancelPending()
            if (openedHolder === holder) openedHolder = null
        }
    }

    inner class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
        private val tv: TextView = v.findViewById(R.id.headerText)
        fun bind(text: String) { tv.text = text }
    }

    inner class RowVH(view: View) : RecyclerView.ViewHolder(view) {
        val swipeContainer: FrameLayout = view.findViewById(R.id.noteSwipeContainer)
        val card: FrameLayout = view.findViewById(R.id.noteCard)
        val title: TextView = view.findViewById(R.id.noteTitle)
        val meta: TextView = view.findViewById(R.id.noteMeta)
        val divider: View = view.findViewById(R.id.noteDivider)
        val deleteLayer: FrameLayout = view.findViewById(R.id.noteDeleteLayer)
        val iconDelete: ImageView = view.findViewById(R.id.noteDeleteIcon)

        private val density = view.resources.displayMetrics.density
        private val revealWidth = 64f * density

        private var note: Note? = null
        private var downX = 0f
        private var downY = 0f
        private var deleting = false
        private val handler = Handler(Looper.getMainLooper())

        init {
            card.setOnTouchListener { _, e -> onTouch(e) }
            deleteLayer.setOnClickListener {
                if (deleting) return@setOnClickListener
                val n = note ?: return@setOnClickListener
                deleting = true
                // 【修复】不能直接用 view，必须用 itemView
                itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onDelete(n)
            }
        }

        private fun onTouch(e: MotionEvent): Boolean {
            if (deleting) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (card.translationX < 0f && e.x > card.width - revealWidth) {
                        val n = note ?: return true
                        deleting = true
                        // 【修复】不能直接用 view，必须用 itemView
                        itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        onDelete(n)
                        return true
                    }
                    downX = e.x; downY = e.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dy) > abs(dx) && abs(dy) > 12f) {
                        card.parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (dx < 0f) {
                        card.parent?.requestDisallowInterceptTouchEvent(true)
                        card.translationX = dx.coerceIn(-revealWidth * 1.2f, 0f)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (card.translationX < 0f) {
                        if (card.translationX < -revealWidth / 2f) {
                            card.animate().translationX(-revealWidth).setDuration(120).start()
                            if (openedHolder !== this) {
                                openedHolder?.closeSilently()
                                openedHolder = this
                            }
                        } else {
                            closeSilently()
                        }
                        return true
                    }
                    if (e.actionMasked == MotionEvent.ACTION_UP && abs(e.x - downX) < 10f && abs(e.y - downY) < 10f) {
                        if (openedHolder != null) { closeSilently(); return true }
                        note?.let(onEdit)
                        return true
                    }
                }
            }
            return true
        }

        fun closeSilently() {
            if (deleting) return
            card.animate().translationX(0f).setDuration(120).start()
            if (openedHolder === this) openedHolder = null
        }

        fun animateOut(onEnd: () -> Unit) {
            if (deleting) return
            deleting = true
            handler.removeCallbacksAndMessages(null)
            val w = swipeContainer.width.toFloat().coerceAtLeast(1f)
            card.animate().translationX(-w).alpha(0f).setDuration(220).withEndAction(onEnd).start()
            swipeContainer.animate().alpha(0f).setDuration(220).start()
        }

        fun cancelPending() {
            handler.removeCallbacksAndMessages(null)
            deleting = false
            card.animate().cancel()
            swipeContainer.animate().cancel()
        }

        fun bind(item: NoteListItem.Row, pos: Int) {
            note = item.note
            deleting = false
            swipeContainer.alpha = 1f
            if (openedHolder !== this) card.translationX = 0f
            card.alpha = 1f

            title.text = item.note.title.ifBlank { "无标题" }
            val timeText = smartDate(item.note.updatedAt, groupHeaderFor(item.note.updatedAt))
            meta.text = if (item.note.preview.isBlank()) timeText else "$timeText  ${item.note.preview}"

            card.setBackgroundResource(if (item.isFirstToday) R.drawable.bg_note_card_highlight else R.drawable.bg_note_card_plain)
            divider.visibility = if (!item.isFirstToday && !item.isLastInGroup) View.VISIBLE else View.GONE

            val lp = (card.layoutParams as? ViewGroup.MarginLayoutParams)
            if (lp != null) {
                lp.topMargin = if (item.isFirstToday) (4 * density).toInt() else 0
                lp.bottomMargin = if (item.isFirstToday) (4 * density).toInt() else 0
                card.layoutParams = lp
            }
        }
    }
}
