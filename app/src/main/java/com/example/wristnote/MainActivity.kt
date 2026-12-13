package com.example.wristnote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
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
    
    // 键盘重试计数器
    private var kbRetryCount = 0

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

        // 边缘渐变遮罩
        rv.isVerticalFadingEdgeEnabled = true
        rv.setFadingEdgeLength((40 * resources.displayMetrics.density).toInt())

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

        val isNewNote = data.size == 1 && data[0].content.isBlank()
        
        // 动态设置窗口软键盘模式
        if (isNewNote) {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        } else {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        // 新建笔记自动进入编辑并强制弹键盘
        if (isNewNote) {
            rv.postDelayed({
                val holder = rv.findViewHolderForAdapterPosition(0) as? BlockAdapter.VH
                if (holder != null) {
                    activePos = 0
                    activeBlock = adapter.blocks[0]
                    mode = Mode.EDITING
                    adapter.editingBlockId = data[0].id
                    holder.enterEdit(0)
                    holder.bindStyle(adapter.blocks[0]) 
                    
                    kbRetryCount = 0
                    showKeyboard()
                }
            }, 150)
        }
    }

    // 窗口焦点监听：只要界面真正拿到焦点，且处于编辑态，强行弹键盘
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && mode == Mode.EDITING) {
            showKeyboard()
        }
    }

    override fun onPause() {
        if (mode == Mode.EDITING || mode == Mode.TEXT_SELECTED) exitEditOrSelect()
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

    // 侧键接管
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == 289 || code == 290) {
            if (event.repeatCount != 0) return true
            if (event.action == KeyEvent.ACTION_DOWN) {
                val now = SystemClock.uptimeMillis()
                if (now - lastKeyTime < 20L) return true
                lastKeyTime = now
                if (code == 289) handleSwipeUp() else handleSwipeDown()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleSwipeUp() {
        when (mode) {
            Mode.BROWSE -> {
                rv.smoothScrollBy(0, -60)
                rv.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            Mode.EDITING -> moveCursor(1)
            Mode.BLOCK_MOVING -> shiftActiveBlock(-1)
            else -> {}
        }
    }

    private fun handleSwipeDown() {
        when (mode) {
            Mode.BROWSE -> {
                rv.smoothScrollBy(0, 60)
                rv.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            Mode.EDITING -> moveCursor(-1)
            Mode.BLOCK_MOVING -> shiftActiveBlock(1)
            else -> {}
        }
    }

    private fun moveCursor(dir: Int) {
        val h = rv.findViewHolderForAdapterPosition(activePos) as? BlockAdapter.VH ?: return
        val et = h.text
        val cur = et.selectionStart
        if (cur < 0) return
        val newPos = (cur + dir).coerceIn(0, et.text.length)
        et.setSelection(newPos)
        
        if (newPos == 0 || newPos == et.text.length) {
            rv.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } else {
            rv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun shiftActiveBlock(dir: Int) {
        val from = activePos; val to = from + dir
        if (from < 0 || to < 0 || to >= adapter.itemCount) {
            rv.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            return
        }
        adapter.moveBlock(from, to)
        activePos = to
        rv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            if (ev.y < 30f && mode != Mode.EDITING) return true
            if (mode == Mode.BLOCK_MOVING) { confirmMove(); return true }
            if (mode == Mode.EDITING) {
                val pos = hitPosition(ev.x, ev.y)
                if (pos != activePos) { rv.post { exitEditOrSelect() }; return true }
            }
            if (mode == Mode.TEXT_SELECTED) {
                val pos = hitPosition(ev.x, ev.y)
                if (pos != activePos) clearTextSelection()
            }
            if (mode == Mode.BLOCK_SELECTED) {
                val pos = hitPosition(ev.x, ev.y)
                if (pos != activePos) clearBlockSelection()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hitPosition(x: Float, y: Float): Int {
        val child = rv.findChildViewUnder(x, y) ?: return -1
        return rv.getChildAdapterPosition(child)
    }

    override fun onTextDoubleTap(position: Int, x: Float, y: Float) {
        if (mode == Mode.EDITING || mode == Mode.BLOCK_MOVING) return
        if (mode == Mode.BLOCK_SELECTED) clearBlockSelection()
        
        val h = rv.findViewHolderForAdapterPosition(position) as? BlockAdapter.VH ?: return
        val et = h.text
        val layout = et.layout ?: return
        val textStr = et.text.toString()
        if (textStr.isEmpty()) return
        
        val xIn = x - et.totalPaddingLeft
        val yIn = y - et.totalPaddingTop
        val line = layout.getLineForVertical(yIn.toInt().coerceAtLeast(0))
        val offset = layout.getOffsetForHorizontal(line, xIn.coerceAtLeast(0f))

        var s = offset.coerceIn(0, textStr.length)
        while (s > 0 && textStr[s - 1].isLetterOrDigit()) s--
        var e = offset.coerceIn(0, textStr.length)
        while (e < textStr.length && textStr[e].isLetterOrDigit()) e++
        if (e <= s) { s = offset; e = (s + 1).coerceAtMost(textStr.length) }

        val b = adapter.blocks[position]
        activeBlock = b; activePos = position; selStart = s; selEnd = e
        mode = Mode.TEXT_SELECTED
        
        et.setTextIsSelectable(true)
        et.requestFocus()
        et.setSelection(s, e)
        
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
        h.bindStyle(b)
        
        hideBlockBar()
        kbRetryCount = 0
        showKeyboard()
    }

    override fun onBlockSwipeLeft(position: Int) {
        if (mode == Mode.EDITING || mode == Mode.BLOCK_MOVING) return
        val b = adapter.blocks[position]
        if (mode == Mode.BLOCK_SELECTED && activeBlock?.id == b.id) { clearBlockSelection(); return }
        if (mode == Mode.TEXT_SELECTED) clearTextSelection()
        if (mode == Mode.BLOCK_SELECTED) clearBlockSelection()

        activeBlock = b; activePos = position; mode = Mode.BLOCK_SELECTED
        adapter.selectedBlockId = b.id
        adapter.notifyItemChanged(position)
        showBlockBar() 
        
        val isBlank = b.content.isBlank()
        findViewById<Button>(R.id.btnBlockStrike).apply {
            text = if (b.isStruck) "取消划线" else "划线"
            visibility = if (isBlank) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.btnBlockMove).visibility = if (isBlank) View.GONE else View.VISIBLE
    }

    private fun showBlockBar() {
        blockBar.visibility = View.VISIBLE
        blockBar.alpha = 0f
        blockBar.translationY = -50f * resources.displayMetrics.density
        blockBar.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun hideBlockBar() {
        if (blockBar.visibility == View.VISIBLE) {
            blockBar.animate().alpha(0f).translationY(-50f * resources.displayMetrics.density).setDuration(150).setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction { blockBar.visibility = View.GONE }.start()
        }
    }

    private fun setupActionBars() {
        findViewById<Button>(R.id.btnCopyText).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            if (selStart < selEnd) {
                val txt = b.content.substring(selStart.coerceAtMost(b.content.length), selEnd.coerceAtMost(b.content.length))
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("wristnote", txt))
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
            }
            clearTextSelection()
        }

        findViewById<Button>(R.id.btnBlockStrike).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            b.isStruck = !b.isStruck
            dbExecutor.execute { db.updateBlock(b) }
            adapter.notifyItemChanged(activePos)
            findViewById<Button>(R.id.btnBlockStrike).text = if (b.isStruck) "取消划线" else "划线"
        }

        findViewById<Button>(R.id.btnBlockEdit).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            val pos = activePos
            if (pos !in adapter.blocks.indices) return@setOnClickListener
            val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH ?: return@setOnClickListener

            hideBlockBar()
            mode = Mode.EDITING
            activeBlock = b; activePos = pos
            adapter.selectedBlockId = null
            adapter.editingBlockId = b.id
            holder.enterEdit(b.content.length)
            adapter.notifyItemChanged(pos)
            kbRetryCount = 0
            showKeyboard()
        }

        findViewById<Button>(R.id.btnBlockMove).setOnClickListener {
            val b = activeBlock ?: return@setOnClickListener
            hideBlockBar()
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
        val h = rv.findViewHolderForAdapterPosition(activePos) as? BlockAdapter.VH ?: run {
            if (kbRetryCount < 10) {
                kbRetryCount++
                rv.postDelayed({ showKeyboard() }, 100)
            }
            return
        }

        h.text.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

        // 标准弹起
        imm.showSoftInput(h.text, InputMethodManager.SHOW_IMPLICIT)

        // 终极保底：如果 100ms 后输入法还是没激活，强制弹起
        h.text.postDelayed({
            if (!imm.isActive) {
                imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
            }
            kbRetryCount = 0
        }, 100)
    }

    private fun exitEditOrSelect() {
        val pos = activePos
        if (pos !in adapter.blocks.indices) return
        val b = adapter.blocks[pos]
        
        var textContent = b.content
        val holder = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
        if (holder != null) {
            textContent = holder.text.text.toString()
            holder.exitEdit()
        }
        adapter.editingBlockId = null

        textContent = textContent.replace("\r\n", "\n").trim('\n')

        if (textContent.contains("\n")) {
            splitBlockIfNeeded(pos, textContent)
        } else {
            if (b.content != textContent) {
                b.content = textContent
                dbExecutor.execute { db.updateBlock(b) }
            }
            adapter.notifyItemChanged(pos)
        }

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(rv.windowToken, 0)
        
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
    }

    private fun splitBlockIfNeeded(position: Int, text: String) {
        val rawLines = text.split("\n")
        val lines = mutableListOf<String>()
        
        for (line in rawLines) {
            if (line.isBlank() && lines.isNotEmpty()) {
                lines[lines.size - 1] = lines.last() + "\n"
            } else if (line.isNotBlank() || lines.isEmpty()) {
                lines.add(line)
            }
        }
        
        if (lines.isEmpty()) return
        
        val currentBlock = adapter.blocks[position]
        currentBlock.content = lines.first()
        dbExecutor.execute { db.updateBlock(currentBlock) }
        adapter.notifyItemChanged(position)

        val newBlocks = mutableListOf<Block>()
        for (i in 1 until lines.size) {
            val b = Block(noteId = noteId, content = lines[i], sortOrder = currentBlock.sortOrder + i)
            newBlocks.add(b)
            dbExecutor.execute { db.insertBlock(b) }
        }
        
        if (newBlocks.isNotEmpty()) {
            adapter.blocks.addAll(position + 1, newBlocks)
            adapter.notifyItemRangeInserted(position + 1, newBlocks.size)
            adapter.blocks.forEachIndexed { idx, b -> b.sortOrder = idx }
            dbExecutor.execute { db.updateBlockSortOrders(adapter.blocks) }
        }
    }

    private fun clearTextSelection() {
        val pos = activePos
        if (pos in adapter.blocks.indices) {
            val h = rv.findViewHolderForAdapterPosition(pos) as? BlockAdapter.VH
            h?.text?.setSelection(0)
            h?.text?.clearFocus()
            adapter.notifyItemChanged(pos)
        }
        textBar.visibility = View.GONE
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
    }

    private fun clearBlockSelection() {
        if (mode == Mode.BLOCK_SELECTED) {
            val pos = activePos
            if (pos in adapter.blocks.indices) adapter.notifyItemChanged(pos)
            hideBlockBar()
            adapter.selectedBlockId = null
            mode = Mode.BROWSE; activeBlock = null; activePos = -1
        }
    }

    private fun confirmMove() {
        adapter.movingBlockId = null
        adapter.blocks.forEachIndexed { i, b -> b.sortOrder = i }
        dbExecutor.execute { db.updateBlockSortOrders(adapter.blocks) }
        val pos = activePos
        if (pos in adapter.blocks.indices) adapter.notifyItemChanged(pos)
        mode = Mode.BROWSE; activeBlock = null; activePos = -1
        hideBlockBar()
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
        val index = adapter.blocks.indexOfFirst { it.sortOrder > b.sortOrder }.let { if (it == -1) adapter.blocks.size else it }
        adapter.insertBlock(b.copy(isDeleted = false, deletedAt = null), index)
        pendingUndoBlock = null
        hideUndo(clear = false)
        Toast.makeText(this, "已撤销", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (mode) {
            Mode.EDITING -> exitEditOrSelect()
            Mode.TEXT_SELECTED -> clearTextSelection()
            Mode.BLOCK_SELECTED -> clearBlockSelection()
            Mode.BLOCK_MOVING -> confirmMove()
            else -> super.onBackPressed()
        }
    }
}
