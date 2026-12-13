package com.example.wristnote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), BlockAdapter.Callbacks {

    private enum class Mode { BROWSE, TEXT_SELECTED, EDITING, BLOCK_SELECTED, BLOCK_MOVING }

    private lateinit var rv: RecyclerView
    private lateinit var adapter: BlockAdapter
    private lateinit var db: WristnoteDbHelper
    private lateinit var textBar: View
    private lateinit var blockBar: View
    private lateinit var undoBar: View
    private lateinit var undoText: TextView
    private lateinit var btnUndo: TextView

    private var noteId: Long = 0L
    private var mode = Mode.BROWSE
    private var activeBlock: Block? = null
    private var activePos = -1
    private var selStart = 0
    private var selEnd = 0
    private var lastKeyTime = 0L
    private var pendingUndoBlock: Block? = null

    private val dbExecutor = Executors.newSingleThreadExecutor()
    private val undoHandler = Handler(Looper.getMainLooper())
    private val hideUndoRunnable = Runnable { hideUndo(clear = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        noteId = intent.getLongExtra("noteId", 0L)
        if (noteId <= 0L) { finish(); return }
        db = WristnoteDbHelper(this)
        if (db.loadNote(noteId) == null) { finish(); return }

        setContentView(R.layout.activity_main)
        rv = findViewById(R.id.recyclerView)
        textBar = findViewById(R.id.textActionBar)
        blockBar = findViewById(R.id.blockActionBar)
        undoBar = findViewById(R.id.undoBar)
        undoText = findViewById(R.id.undoText)
        btnUndo = findViewById(R.id.btnUndo)

        rv.layoutManager = LinearLayoutManager(this)
        rv.itemAnimator = null
        rv.setHasFixedSize(true)

        val data = db.loadBlocks(noteId).toMutableList()
        if (data.isEmpty()) {
            db.insertBlock(Block(noteId = noteId, content = "", sortOrder = 0))
            data.addAll(db.loadBlocks(noteId))
        }
        adapter = BlockAdapter(data, this)
        rv.adapter = adapter

        setupActionBars()

        btnUndo.setOnClickListener { undoBlockDelete() }

        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
    }

    override fun onPause() {
        if (mode == Mode.EDITING) exitEditMode()
        super.onPause()
        saveNoteMeta()
    }

    private fun saveNoteMeta() {
        val blocks = adapter.blocks
        val firstNonEmpty = blocks.firstOrNull { it.content.isNotBlank() }
        val title = firstNonEmpty?.content?.lineSequence()?.firstOrNull()?.take(30) ?: "新笔记"
        val preview = blocks.asSequence()
            .filter { it.id != firstNonEmpty?.id && it.content.isNotBlank() }
            .map { it.content.replace("\n", " ") }
            .joinToString(" ").take(40)
        dbExecutor.execute { db.updateNoteMeta(noteId, title, preview) }
    }

    override fun onDestroy() {
        super.onDestroy()
        undoHandler.removeCallbacksAndMessages(null)
        dbExecutor.shutdown()
    }

    // ======== 侧键 ========
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == 289 || code == 290) {
            if (event.repeatCount != 0) return true
            if (event.action == KeyEvent.ACTION_DOWN) {
                val now = SystemClock.uptimeMillis()
                if (now - lastKeyTime < 80L) return true
                lastKeyTime = now
                if (code == 289) handleSwipeUp() else handleSwipeDown()
            }
            return true
        }
        return super.dispatchKeyEvent(event) // 288 完全放行
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.y < 30f) return true
        if (ev.action == MotionEvent.ACTION_DOWN) {
            if (mode == Mode.BLOCK_MOVING) { confirmMove(); return true }
            if (mode == Mode.EDITING) {
                val pos = hitPosition(ev.x, ev.y)
                if (pos != activePos) { exitEditMode(); return true }
            }
            if (mode == Mode.TEXT_SELECTED || mode == Mode.BLOCK_SELECTED) {
                val pos = hitPosition(ev.x, ev.y)
                if (pos != activePos) {
                    if (mode == Mode.TEXT_SELECTED) clearTextSelection() else clearBlockSelection()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hitPosition(x: Float, y: Float): Int {
        val child = rv.findChildViewUnder(x, y) ?: return -1
        return rv.getChildAdapterPosition(child)
    }

    private fun handleSwipeUp() {
        when (mode) {
            Mode.BROWSE -> rv.scrollBy(0, -200)
            Mode.EDITING -> moveCursor(-1)
            Mode.BLOCK_MOVING -> shiftActiveBlock(-1)
            else -> {}
        }
    }

    private fun handleSwipeDown() {
        when (mode) {
            Mode.BROWSE -> rv.scrollBy(0, 200)
            Mode.EDITING -> moveCursor(1)
            Mode.BLOCK_MOVING -> shiftActiveBlock(1)
            else -> {}
        }
    }

    private fun moveCursor(dir: Int) {
        val h = rv.findViewHolderForAdapterPosition(activePos) as? BlockAdapter.VH ?: return
        val et = h.text
        val cur = et.selectionStart
        if (cur < 0) return
        et.setSelection((cur + dir).coerceIn(0, et.text.length))
    }

    private fun shiftActiveBlock(dir: Int) {
        val from = activePos; val to = from + dir
        if (from < 0 || to < 0 || to >= adapter.itemCount) return
        adapter.moveBlock(from, to)
        activePos = to
    }

    private fun confirmMove() {
        adapter.movingBlockId = null
        adapter.blocks.forEachIndexed { i, b -> b.sortOrder = i }
        dbExecutor.execute { db.updateBlockSortOrders(adapter.blocks) }
        val pos = activePos
        if (pos in adapter.blocks.indices) adapter.notifyItemChanged(pos)
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
        blockBar.visibility = View.GONE
        Toast.makeText(this, "已落地", Toast.LENGTH_SHORT).show()
    }

    // ======== 文字双击 ========
    override fun onTextDoubleTap(position: Int, x: Float, y: Float) {
        if (mode == Mode.EDITING || mode == Mode.BLOCK_MOVING) return
        if (mode == Mode.BLOCK_SELECTED) clearBlockSelection()
        val h = rv.findViewHolderForAdapterPosition(position) as? BlockAdapter.VH ?: return
        val et = h.text
        val layout = et.layout ?: return
        val text = et.text.toString()
        if (text.isEmpty()) return
        
        val xIn = x - et.totalPaddingLeft
        val yIn = y - et.totalPaddingTop
        val line = layout.getLineForVertical(yIn.toInt().coerceAtLeast(0))
        val offset = layout.getOffsetForHorizontal(line, xIn.coerceAtLeast(0f))

        // 替代隐藏 API WordIterator 的手写逻辑
        var s = offset.coerceIn(0, text.length)
        while (s > 0 && text[s - 1].isLetterOrDigit()) s--
        var e = offset.coerceIn(0, text.length)
        while (e < text.length && text[e].isLetterOrDigit()) e++
        if (e <= s) {
            s = offset.coerceIn(0, text.length)
            e = (s + 1).coerceAtMost(text.length)
        }

        val b = adapter.blocks[position]
        b._highlightRange = s until e
        activeBlock = b; activePos = position; selStart = s; selEnd = e
        mode = Mode.TEXT_SELECTED
        adapter.notifyItemChanged(position)
        textBar.visibility = View.VISIBLE
    }

    override fun onTextLongPress(position: Int, x: Float, y: Float) {
        if (mode == Mode.BLOCK_MOVING) return
        if (mode == Mode.TEXT_SELECTED) clearTextSelection()
        val h = rv.findViewHolderForAdapterPosition(position) as? BlockAdapter.VH ?: return
        val et = h.text
        val layout = et.layout ?: return
        val xIn = x - et.totalPaddingLeft
        val yIn = y - et.totalPaddingTop
        val line = layout.getLineForVertical(yIn.toInt().coerceAtLeast(0))
        val cursor = layout.getOffsetForHorizontal(line, xIn.coerceAtLeast(0f))

        val b = adapter.blocks[position]
        activeBlock = b; activePos = position; mode = Mode.EDITING
        adapter.editingBlockId = b.id
        h.enterEdit(cursor)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(et.windowToken, 0)
        textBar.visibility = View.GONE
        blockBar.visibility = View.GONE
        adapter.notifyItemChanged(position)
        Toast.makeText(this, "侧键移光标 · 轻点弹键盘", Toast.LENGTH_SHORT).show()
    }

    // ======== 左滑块选中 ========
    override fun onBlockSwipeLeft(position: Int) {
        if (mode == Mode.EDITING || mode == Mode.BLOCK_MOVING) return
        val b = adapter.blocks[position]
        if (mode == Mode.BLOCK_SELECTED && activeBlock?.id == b.id) { clearBlockSelection(); return }
        if (mode == Mode.TEXT_SELECTED) clearTextSelection()
        if (mode == Mode.BLOCK_SELECTED) clearBlockSelection()

        activeBlock = b; activePos = position; mode = Mode.BLOCK_SELECTED
        adapter.selectedBlockId = b.id
        adapter.notifyItemChanged(position)
        blockBar.visibility = View.VISIBLE
        findViewById<Button>(R.id.btnBlockStrike).text = if (b.isStruck) "取消划线" else "划线"
    }

    // ======== 操作条 ========
    private fun setupActionBars() {
        findViewById<Button>(R.id.btnCopy).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            if (selStart < selEnd) {
                val txt = b.content.substring(
                    selStart.coerceAtMost(b.content.length),
                    selEnd.coerceAtMost(b.content.length)
                )
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("wristnote", txt))
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
            }
            clearTextSelection()
        }

        findViewById<Button>(R.id.btnTextStrike).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            adapter.addStrikeRange(b.id, selStart until selEnd)
            adapter.notifyItemChanged(activePos)
            Toast.makeText(this, "已划线", Toast.LENGTH_SHORT).show()
            clearTextSelection()
        }

        findViewById<Button>(R.id.btnEdit).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            val pos = activePos; val start = selStart
            if (pos !in adapter.blocks.indices) return@setOnClickListener
            val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
                ?: return@setOnClickListener

            // 只清视觉，不重置状态，避免 activePos 变 -1
            adapter.blocks[pos]._highlightRange = null
            textBar.visibility = View.GONE

            mode = Mode.EDITING
            activeBlock = b; activePos = pos
            adapter.editingBlockId = b.id
            holder.enterEdit(start)
            adapter.notifyItemChanged(pos)
            showKeyboard()
        }

        findViewById<Button>(R.id.btnBlockStrike).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            b.isStruck = !b.isStruck
            dbExecutor.execute { db.updateBlock(b) }
            adapter.notifyItemChanged(activePos)
            findViewById<Button>(R.id.btnBlockStrike).text =
                if (b.isStruck) "取消划线" else "划线"
        }

        findViewById<Button>(R.id.btnBlockEdit).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            val pos = activePos
            if (pos !in adapter.blocks.indices) return@setOnClickListener
            val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
                ?: return@setOnClickListener

            blockBar.visibility = View.GONE
            mode = Mode.EDITING
            activeBlock = b; activePos = pos
            adapter.selectedBlockId = null
            adapter.editingBlockId = b.id
            holder.enterEdit(b.content.length)
            adapter.notifyItemChanged(pos)
            showKeyboard()
        }

        findViewById<Button>(R.id.btnBlockMove).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            blockBar.visibility = View.GONE
            mode = Mode.BLOCK_MOVING
            adapter.movingBlockId = b.id
            adapter.selectedBlockId = null
            adapter.notifyItemChanged(activePos)
        }

        findViewById<Button>(R.id.btnBlockDelete).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            val pos = activePos
            val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
            if (holder == null) {
                adapter.removeBlock(pos)
                dbExecutor.execute { db.softDeleteBlock(b.id) }
                showUndo(b)
            } else {
                holder.animateOut {
                    val cur = adapter.blocks.indexOfFirst { it.id == b.id }
                    if (cur != -1) adapter.removeBlock(cur)
                    dbExecutor.execute { db.softDeleteBlock(b.id) }
                    showUndo(b)
                }
            }
            clearBlockSelection()
        }
    }

    private fun showKeyboard() {
        val h = rv.findViewHolderForAdapterPosition(activePos) as? BlockAdapter.VH ?: return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(h.text, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun exitEditMode() {
        val pos = activePos
        val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
        if (holder != null) {
            holder.text.apply {
                isFocusable = false; isFocusableInTouchMode = false
                isCursorVisible = false; clearFocus()
            }
            val b = adapter.blocks.getOrNull(pos)
            if (b != null) {
                b.content = holder.text.text.toString()
                dbExecutor.execute { db.updateBlock(b) }
            }
        }
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(rv.windowToken, 0)
        adapter.editingBlockId = null
        if (pos in adapter.blocks.indices) adapter.notifyItemChanged(pos)
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
    }

    private fun clearTextSelection() {
        val pos = activePos
        if (pos in adapter.blocks.indices) {
            adapter.blocks[pos]._highlightRange = null
            adapter.notifyItemChanged(pos)
        }
        textBar.visibility = View.GONE
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
        selStart = 0; selEnd = 0
    }

    private fun clearBlockSelection() {
        if (mode == Mode.BLOCK_SELECTED) {
            val pos = activePos
            if (pos in adapter.blocks.indices) adapter.notifyItemChanged(pos)
            blockBar.visibility = View.GONE
            adapter.selectedBlockId = null
            mode = Mode.BROWSE; activeBlock = null; activePos = -1
        }
    }

    private fun showUndo(block: Block) {
        pendingUndoBlock = block
        undoText.text = "已删除"
        undoBar.visibility = View.VISIBLE
        undoBar.alpha = 0f
        undoBar.animate().alpha(1f).setDuration(150).start()
        undoHandler.removeCallbacks(hideUndoRunnable)
        undoHandler.postDelayed(hideUndoRunnable, 5000L)
    }

    private fun hideUndo(clear: Boolean) {
        undoBar.animate().alpha(0f).setDuration(150).withEndAction {
            undoBar.visibility = View.GONE
            if (clear) pendingUndoBlock = null
        }.start()
    }

    private fun undoBlockDelete() {
        val b = pendingUndoBlock ?: return
        undoHandler.removeCallbacks(hideUndoRunnable)
        dbExecutor.execute { db.restoreBlock(b.id) }
        val index = adapter.blocks.indexOfFirst { it.sortOrder > b.sortOrder }
            .let { if (it == -1) adapter.blocks.size else it }
        adapter.insertBlock(b.copy(isDeleted = false, deletedAt = null), index)
        pendingUndoBlock = null
        hideUndo(clear = false)
        Toast.makeText(this, "已撤销", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (mode) {
            Mode.EDITING -> exitEditMode()
            Mode.BLOCK_SELECTED -> clearBlockSelection()
            Mode.TEXT_SELECTED -> clearTextSelection()
            Mode.BLOCK_MOVING -> confirmMove()
            else -> super.onBackPressed()
        }
    }
}
