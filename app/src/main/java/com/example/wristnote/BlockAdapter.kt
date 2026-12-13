package com.example.wristnote

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

class BlockAdapter(
    val blocks: MutableList<Block>,
    private val callbacks: Callbacks
) : RecyclerView.Adapter<BlockAdapter.VH>() {

    var selectedBlockId: String? = null
    var movingBlockId: String? = null
    var editingBlockId: String? = null

    private val strikeRanges = HashMap<String, MutableList<IntRange>>()

    interface Callbacks {
        fun onTextDoubleTap(position: Int, x: Float, y: Float)
        fun onTextLongPress(position: Int, x: Float, y: Float)
        fun onBlockSwipeLeft(position: Int)
    }

    fun insertBlock(block: Block, index: Int) {
        val safe = index.coerceIn(0, blocks.size)
        blocks.add(safe, block)
        notifyItemInserted(safe)
        if (safe < blocks.size - 1) notifyItemRangeChanged(safe + 1, blocks.size - safe - 1)
    }

    fun removeBlock(position: Int) {
        if (position !in blocks.indices) return
        blocks.removeAt(position)
        notifyItemRemoved(position)
    }

    fun moveBlock(from: Int, to: Int) {
        val b = blocks.removeAt(from)
        blocks.add(to, b)
        notifyItemMoved(from, to)
        notifyItemChanged(to)
        if (from != to) notifyItemChanged(from)
    }

    fun addStrikeRange(blockId: String, range: IntRange) {
        strikeRanges.getOrPut(blockId) { ArrayList() }.add(range)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_block, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(blocks[position])
    }

    override fun getItemCount() = blocks.size

    override fun onViewRecycled(holder: VH) {
        super.onViewRecycled(holder)
        holder.cancelPending()
    }

    private fun buildSpanned(block: Block): CharSequence {
        val sp = SpannableString(block.content)
        if (block.isStruck) {
            sp.setSpan(StrikethroughSpan(), 0, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(ForegroundColorSpan(0xFF8E8E93.toInt()), 0, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        strikeRanges[block.id]?.forEach { r ->
            val s = r.first.coerceIn(0, sp.length)
            val e = (r.last + 1).coerceIn(s, sp.length)
            if (e > s) sp.setSpan(StrikethroughSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sp
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val container: FrameLayout = view.findViewById(R.id.blockContainer)
        val text: EditText = view.findViewById(R.id.blockText)

        private val density = view.resources.displayMetrics.density
        private val swipeThreshold = 60f * density

        private var block: Block? = null
        private var downX = 0f
        private var downY = 0f
        private var lastTap = 0L
        private var leftSwipeReady = false
        private var dragged = false
        private var longPressFired = false
        private var deleting = false
        private val handler = Handler(Looper.getMainLooper())

        private val longPressRunnable = Runnable {
            longPressFired = true
            val pos = bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@Runnable
            callbacks.onTextLongPress(pos, downX, downY)
        }

        init {
            text.setOnTouchListener { _, e -> handleTouch(e) }
        }

        fun enterEdit(cursor: Int) {
            val currentText = text.text.toString()
            if (currentText.isNotEmpty() && !currentText.endsWith("\n")) {
                text.append("\n")
            }
            
            text.isFocusable = true
            text.isFocusableInTouchMode = true
            text.isCursorVisible = true
            text.setTextIsSelectable(false)
            
            text.requestFocus()
            text.setSelection(cursor.coerceIn(0, text.text.length))
            text.parent?.requestDisallowInterceptTouchEvent(true)
        }

        fun exitEdit() {
            text.isFocusable = false
            text.isFocusableInTouchMode = false
            text.isCursorVisible = false
            text.setTextIsSelectable(true)
            text.clearFocus()
            text.setSelection(0)
        }

        private fun handleTouch(e: MotionEvent): Boolean {
            val pos = bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return true
            val curBlock = block ?: return true

            if (curBlock.id == editingBlockId) {
                text.parent?.requestDisallowInterceptTouchEvent(true)
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    if (longPressFired) {
                        longPressFired = false
                        return true
                    }
                    if (!text.isFocused) text.requestFocus()
                    val layout = text.layout
                    if (layout != null) {
                        val xIn = e.x - text.totalPaddingLeft
                        val yIn = e.y - text.totalPaddingTop
                        val line = layout.getLineForVertical(yIn.toInt().coerceAtLeast(0))
                        val offset = layout.getOffsetForHorizontal(line, xIn.coerceAtLeast(0f))
                        text.setSelection(offset.coerceIn(0, text.text.length))
                    }
                    val imm = text.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.showSoftInput(text, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
                return true 
            }

            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y
                    leftSwipeReady = false; dragged = false; longPressFired = false
                    handler.postDelayed(longPressRunnable, 400L)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dy) > 30) handler.removeCallbacks(longPressRunnable)
                    if (longPressFired) return true
                    if (abs(dx) > 12) dragged = true
                    
                    val canSwipe = selectedBlockId == null && movingBlockId == null && editingBlockId == null
                    if (canSwipe && abs(dy) < 60f) {
                        if (dx < 0f) {
                            container.translationX = (dx * 0.4f).coerceIn(-24f * density, 0f)
                            if (dx < -swipeThreshold) leftSwipeReady = true
                        } else if (dx > 12f && abs(dx) > abs(dy)) {
                            container.translationX = 0f
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (container.translationX < 0f) {
                        container.animate().translationX(0f).setDuration(120).start()
                        if (leftSwipeReady) {
                            leftSwipeReady = false
                            callbacks.onBlockSwipeLeft(pos)
                            return true
                        }
                        return true
                    }
                    if (!dragged && !longPressFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTap < 300L) {
                            callbacks.onTextDoubleTap(pos, downX, downY)
                            lastTap = 0
                        } else {
                            lastTap = now
                        }
                    }
                }
            }
            return true
        }

        fun animateOut(onEnd: () -> Unit) {
            if (deleting) return
            deleting = true
            handler.removeCallbacks(longPressRunnable)
            val w = container.width.toFloat().coerceAtLeast(1f)
            container.animate().translationX(-w).alpha(0f).setDuration(220)
                .withEndAction(onEnd).start()
        }

        fun cancelPending() {
            handler.removeCallbacks(longPressRunnable)
            deleting = false
            container.animate().cancel()
        }

        fun bind(b: Block) {
            block = b
            deleting = false
            container.translationX = 0f
            container.alpha = 1f
            
            if (b.id != editingBlockId) {
                text.setText(buildSpanned(b), TextView.BufferType.SPANNABLE)
                exitEdit()
            } else {
                // 【核心修复】正在编辑的块，如果失去焦点，立刻强制抢回来
                text.isFocusable = true
                text.isFocusableInTouchMode = true
                text.isCursorVisible = true
                text.setTextIsSelectable(false)
                if (!text.hasFocus()) {
                    text.requestFocus()
                    text.postDelayed({
                        text.requestFocus()
                    }, 50)
                }
            }
            bindStyle(b)
        }

        fun bindStyle(b: Block) {
            val bgRes = when {
                b.id == selectedBlockId -> R.drawable.bg_card_selected
                b.id == editingBlockId -> R.drawable.bg_card_editing
                else -> R.drawable.bg_card
            }
            container.setBackgroundResource(bgRes)
            container.alpha = if (b.id == movingBlockId) 0.5f else 1f
            val (size, color, bold) = when (b.type) {
                "heading" -> Triple(22f, Color.WHITE, true)
                "tip" -> Triple(12f, 0xFF8E8E93.toInt(), false)
                else -> Triple(15f, Color.WHITE, false)
            }
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            text.setTextColor(color)
            text.setTypeface(Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL))
        }
    }
}
