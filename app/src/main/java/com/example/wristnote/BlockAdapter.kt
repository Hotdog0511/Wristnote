package com.example.wristnote

import android.graphics.Color
import android.graphics.Typeface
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
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

class BlockAdapter(
    val blocks: MutableList<Block>,
    private val callbacks: Callbacks
) : RecyclerView.Adapter<BlockAdapter.VH>() {

    var selectedBlockId: String? = null
    var movingBlockId: String? = null

    private val strikeRanges = HashMap<String, MutableList<IntRange>>()

    interface Callbacks {
        fun onTextClick(position: Int)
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
        if (position < blocks.size) {
            notifyItemRangeChanged(position, blocks.size - position)
        }
    }

    fun moveBlock(from: Int, to: Int) {
        if (from !in blocks.indices || to !in blocks.indices) return
        val b = blocks.removeAt(from)
        blocks.add(to, b)
        notifyItemMoved(from, to)
        notifyItemChanged(to)
        if (from != to) notifyItemChanged(from)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_block, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(blocks[position])
    }

    override fun getItemCount() = blocks.size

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
        private var leftSwipeReady = false
        private var dragged = false

        init {
            // 彻底禁用 EditText 的焦点能力，让它沦为一个可以滑动的 TextView
            text.isFocusable = false
            text.isFocusableInTouchMode = false
            text.isLongClickable = false
            text.isCursorVisible = false

            text.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.x; downY = e.y
                        leftSwipeReady = false; dragged = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.x - downX
                        val dy = e.y - downY
                        if (abs(dx) > 12) dragged = true
                        
                        val canSwipe = selectedBlockId == null && movingBlockId == null
                        if (canSwipe && abs(dy) < 60f) {
                            if (dx < 0f) {
                                container.translationX = (dx * 0.4f).coerceIn(-24f * density, 0f)
                                if (dx < -swipeThreshold) leftSwipeReady = true
                            } else if (dx > 12f && abs(dx) > abs(dy)) {
                                container.translationX = 0f
                                return@setOnTouchListener true
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (container.translationX < 0f) {
                            container.animate().translationX(0f).setDuration(120).start()
                            if (leftSwipeReady) {
                                leftSwipeReady = false
                                callbacks.onBlockSwipeLeft(bindingAdapterPosition)
                                return@setOnTouchListener true
                            }
                            return@setOnTouchListener true
                        }
                        if (!dragged && e.actionMasked == MotionEvent.ACTION_UP) {
                            callbacks.onTextClick(bindingAdapterPosition)
                        }
                    }
                }
                true
            }
        }

        fun bind(b: Block) {
            block = b
            container.translationX = 0f
            container.alpha = 1f
            
            text.setText(buildSpanned(b), android.widget.TextView.BufferType.SPANNABLE)
            bindStyle(b)
        }

        fun bindStyle(b: Block) {
            val bgRes = when {
                b.id == selectedBlockId -> R.drawable.bg_card_selected
                b.id == movingBlockId -> R.drawable.bg_card_editing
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
