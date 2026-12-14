package com.example.wristnote

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.util.TypedValue
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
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
        private var deleting = false

        // 🌟 用 GestureDetector 替代手写 Handler，完美处理单击、双击、长按
        private val gestureDetector = GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (isSwiped) {
                    container.animate().translationX(0f).setDuration(120).start()
                    isSwiped = false
                } else {
                    callbacks.onTextClick(bindingAdapterPosition)
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!isSwiped) {
                    itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    callbacks.onTextLongPress(bindingAdapterPosition)
                }
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isSwiped) {
                    itemView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks.onTextDoubleTap(bindingAdapterPosition)
                }
                return true
            }
        })

        init {
            container.setOnTouchListener { _, e ->
                if (deleting) return@setOnTouchListener true

                // 将事件传递给手势探测器
                gestureDetector.onTouchEvent(e)

                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.x; downY = e.y
                        initialTranslation = container.translationX
                        isSwiped = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.x - downX
                        val dy = e.y - downY
                        if (!isSwiped && abs(dx) > 15f) {
                            isSwiped = true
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
                        if (isSwiped) {
                            if (container.translationX < -revealWidth / 2f) {
                                container.animate().translationX(-revealWidth).setDuration(120).start()
                            } else {
                                container.animate().translationX(0f).setDuration(120).start()
                            }
                            return@setOnTouchListener true
                        }
                    }
                }
                return@setOnTouchListener true
            }

            // 🌟 底层红区点击
            deleteLayer.setOnClickListener {
                if (deleting) return@setOnClickListener
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    callbacks.onBlockDelete(pos)
                }
            }
        }

        fun animateOut(onEnd: () -> Unit) {
            if (deleting) return
            deleting = true
            val w = container.width.toFloat().coerceAtLeast(1f)
            container.animate().translationX(-w).alpha(0f).setDuration(220).withEndAction(onEnd).start()
        }

        fun bind(b: Block) {
            block = b
            deleting = false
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
