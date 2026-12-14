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
import android.view.HapticFeedbackConstants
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

    private val strikeRanges = HashMap<String, MutableList<IntRange>>()
    var openedHolder: VH? = null

    interface Callbacks {
        fun onTextClick(position: Int)
        fun onTextLongPress(position: Int)
        fun onTextDoubleTap(position: Int)
        fun onBlockDelete(position: Int)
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
        if (openedHolder === holder) openedHolder = null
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
        val deleteLayer: FrameLayout = view.findViewById(R.id.blockDeleteLayer)
        val text: EditText = view.findViewById(R.id.blockText)

        private val density = view.resources.displayMetrics.density
        private val revealWidth = 72f * density

        private var block: Block? = null
        private var downX = 0f
        private var downY = 0f
        private var initialTranslation = 0f
        private var isSwiped = false
        private var dragging = false
        private var deleting = false
        private var lastTapTime = 0L
        
        private val handler = Handler(Looper.getMainLooper())
        private var longPressRunnable: Runnable? = null

        init {
            text.isFocusable = false
            text.isFocusableInTouchMode = false
            text.isLongClickable = false

            container.setOnTouchListener { _, e ->
                if (deleting) return@setOnTouchListener true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.x; downY = e.y
                        initialTranslation = container.translationX
                        isSwiped = false
                        dragging = false
                        
                        // 启动长按计时
                        longPressRunnable?.let { handler.removeCallbacks(it) }
                        val runnable = Runnable {
                            if (!isSwiped && !dragging && !deleting) {
                                itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                callbacks.onTextLongPress(bindingAdapterPosition)
                            }
                        }
                        longPressRunnable = runnable
                        handler.postDelayed(runnable, 500L)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.x - downX
                        val dy = e.y - downY
                        
                        if (abs(dx) > 15f || abs(dy) > 15f) {
                            dragging = true
                            longPressRunnable?.let { handler.removeCallbacks(it) }
                        }
                        
                        if (!isSwiped && abs(dx) > 15f && abs(dx) > abs(dy)) {
                            isSwiped = true
                            if (openedHolder !== this) {
                                openedHolder?.closeSilently()
                                openedHolder = this
                            }
                            container.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        
                        if (isSwiped) {
                            if (abs(dy) > abs(dx) && abs(dy) > 15f && initialTranslation == 0f) {
                                container.parent?.requestDisallowInterceptTouchEvent(false)
                                return@setOnTouchListener false
                            }
                            var newTranslation = initialTranslation + dx
                            newTranslation = newTranslation.coerceIn(-revealWidth * 1.2f, 0f)
                            container.translationX = newTranslation
                            return@setOnTouchListener true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        longPressRunnable?.let { handler.removeCallbacks(it) }
                        if (isSwiped) {
                            if (container.translationX < -revealWidth / 2f) {
                                container.animate().translationX(-revealWidth).setDuration(120).start()
                            } else {
                                closeSilently()
                            }
                            return@setOnTouchListener true
                        }
                        
                        // 统一判定点击
                        if (abs(e.x - downX) < 15f && abs(e.y - downY) < 15f) {
                            if (initialTranslation < 0f) {
                                if (e.x > container.width - revealWidth) {
                                    if (!deleting) {
                                        deleting = true
                                        itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                        callbacks.onBlockDelete(bindingAdapterPosition)
                                    }
                                } else {
                                    closeSilently()
                                }
                            } else if (openedHolder != null) {
                                openedHolder?.closeSilently()
                            } else {
                                val now = SystemClock.uptimeMillis()
                                if (now - lastTapTime < 300L) {
                                    itemView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    callbacks.onTextDoubleTap(bindingAdapterPosition)
                                    lastTapTime = 0L
                                } else {
                                    lastTapTime = now
                                    callbacks.onTextClick(bindingAdapterPosition)
                                }
                            }
                            return@setOnTouchListener true
                        }
                    }
                }
                return@setOnTouchListener true
            }
        }

        fun closeSilently() {
            container.animate().translationX(0f).setDuration(120).start()
            if (openedHolder === this) openedHolder = null
            isSwiped = false
        }

        fun animateOut(onEnd: () -> Unit) {
            if (deleting) return
            deleting = true
            handler.removeCallbacksAndMessages(null)
            val w = container.width.toFloat().coerceAtLeast(1f)
            container.animate().translationX(-w).alpha(0f).setDuration(220).withEndAction(onEnd).start()
        }

        fun cancelPending() {
            handler.removeCallbacksAndMessages(null)
            deleting = false
            container.animate().cancel()
        }

        fun bind(b: Block) {
            block = b
            deleting = false
            if (openedHolder !== this) {
                container.translationX = 0f
                isSwiped = false
            }
            container.alpha = 1f
            text.setText(buildSpanned(b), TextView.BufferType.SPANNABLE)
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
