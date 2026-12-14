package com.example.wristnote

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

sealed interface NoteListItem {
    val stableKey: String
    data class Header(val text: String) : NoteListItem { override val stableKey get() = "h_$text" }
    data class Row(val note: Note, val isFirstToday: Boolean, val isLastInGroup: Boolean, val isRecentlyEdited: Boolean) : NoteListItem {
        override val stableKey get() = "n_${note.id}"
    }
}

fun buildNoteItems(notes: List<Note>, lastEditedId: Long): List<NoteListItem> {
    if (notes.isEmpty()) return emptyList()
    val sorted = notes.sortedByDescending { it.updatedAt }
    val grouped = sorted.groupBy { groupHeaderFor(it.updatedAt) }
    val out = ArrayList<NoteListItem>()
    grouped.forEach { (header, list) ->
        out.add(NoteListItem.Header(header))
        list.forEachIndexed { i, n ->
            out.add(NoteListItem.Row(n, header == "今天" && i == 0, i == list.lastIndex, n.id == lastEditedId))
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
            is NoteListItem.Row -> (holder as RowVH).bind(item)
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
        val deleteLayer: FrameLayout = view.findViewById(R.id.noteDeleteLayer)

        private val density = view.resources.displayMetrics.density
        private val revealWidth = 72f * density
        private var lastTopMargin = -1
        private var lastBottomMargin = -1

        private var note: Note? = null
        private var downX = 0f
        private var downY = 0f
        private var initialTranslation = 0f
        private var isSwiped = false
        private var deleting = false
        private val handler = Handler(Looper.getMainLooper())

        init {
            itemView.setOnTouchListener { _, e -> onTouch(e) }
        }

        private fun onTouch(e: MotionEvent): Boolean {
            if (deleting) return true
            
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    initialTranslation = card.translationX
                    isSwiped = false
                    
                    // 👇【修复1】：按下时立刻禁止 RecyclerView 拦截，把事件交给我们自己处理
                    itemView.parent?.requestDisallowInterceptTouchEvent(true)
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    
                    if (!isSwiped) {
                        // 判定滑动意图
                        if (abs(dy) > abs(dx) && abs(dy) > 15f) {
                            // 如果判定为垂直滑动，立刻把事件还给 RecyclerView 去滚动
                            itemView.parent?.requestDisallowInterceptTouchEvent(false)
                            return false 
                        } else if (abs(dx) > abs(dy) && abs(dx) > 15f) {
                            // 如果判定为水平滑动，锁死事件
                            isSwiped = true
                            if (openedHolder !== this) {
                                openedHolder?.closeSilently()
                                openedHolder = this
                            }
                        }
                    }
                    
                    if (isSwiped) {
                        var newTranslation = initialTranslation + dx
                        newTranslation = newTranslation.coerceIn(-revealWidth * 1.2f, 0f)
                        card.translationX = newTranslation
                        return true
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // 1. 如果发生了滑动，执行吸附逻辑
                    if (isSwiped) {
                        if (card.translationX < -revealWidth / 2f) {
                            card.animate().translationX(-revealWidth).setDuration(120).start()
                        } else {
                            closeSilently()
                        }
                        return true
                    }
                    
                    // 2. 纯点击逻辑（没有发生明显的滑动）
                    if (abs(e.x - downX) < 15f && abs(e.y - downY) < 15f) {
                        if (initialTranslation < 0f) {
                            // 卡片处于滑开状态，判断是否点在了红区
                            val rect = Rect()
                            deleteLayer.getGlobalVisibleRect(rect)
                            
                            // 👇【修复2】：直接获取红区在屏幕上的绝对坐标，不依赖数学公式
                            if (rect.contains(e.rawX.toInt(), e.rawY.toInt())) {
                                val n = note ?: return true
                                deleting = true
                                itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onDelete(n)
                            } else {
                                // 没点到红区，把卡片收回去
                                closeSilently()
                            }
                        } else if (openedHolder != null) {
                            // 当前是未滑开的卡片，但列表里有其他滑开的卡片，点击收起它们
                            openedHolder?.closeSilently()
                        } else {
                            // 正常点击，进入编辑页
                            note?.let(onEdit)
                        }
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
            isSwiped = false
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

        fun bind(item: NoteListItem.Row) {
            note = item.note
            deleting = false
            swipeContainer.alpha = 1f
            
            if (openedHolder !== this) {
                card.translationX = 0f
                isSwiped = false
            }
            card.alpha = 1f

            title.text = item.note.title.ifBlank { "无标题" }
            val timeText = smartDate(item.note.updatedAt, groupHeaderFor(item.note.updatedAt))
            meta.text = if (item.note.preview.isBlank()) timeText else "$timeText  ${item.note.preview}"

            val targetBgRes = if (item.isRecentlyEdited) R.drawable.bg_note_card_highlight else R.drawable.bg_note_card_plain
            if (card.getTag(R.id.noteCard) != targetBgRes) {
                card.setBackgroundResource(targetBgRes)
                card.setTag(R.id.noteCard, targetBgRes)
            }

            val margin = (8 * density).toInt()
            val topMargin = if (item.isFirstToday) (16 * density).toInt() else margin

            if (topMargin != lastTopMargin || margin != lastBottomMargin) {
                lastTopMargin = topMargin
                lastBottomMargin = margin
                (card.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.topMargin = topMargin
                    it.bottomMargin = margin
                    card.layoutParams = it
                }
                (deleteLayer.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.topMargin = topMargin
                    it.bottomMargin = margin
                    deleteLayer.layoutParams = it
                }
            }
        }
    }
}
