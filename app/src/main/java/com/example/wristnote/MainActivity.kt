package com.example.wristnote

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), BlockAdapter.Callbacks {

    private lateinit var rv: RecyclerView
    private lateinit var adapter: BlockAdapter
    private lateinit var db: WristnoteDbHelper
    private lateinit var undoBar: View
    private lateinit var undoText: TextView
    private lateinit var btnUndo: TextView

    private var noteId: Long = 0L
    private var lastKeyTime = 0L
    private var pendingUndoBlock: Block? = null
    private var pendingUndoPos = -1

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
        undoBar = findViewById(R.id.undoBar)
        undoText = findViewById(R.id.undoText)
        btnUndo = findViewById(R.id.btnUndo)

        rv.isVerticalFadingEdgeEnabled = true
        rv.setFadingEdgeLength((40 * resources.displayMetrics.density).toInt())
        rv.layoutManager = LinearLayoutManager(this)
        rv.itemAnimator = DefaultItemAnimator().apply {
            addDuration = 300; removeDuration = 300; moveDuration = 300; changeDuration = 300
        }
        rv.setHasFixedSize(true)

        val data = db.loadBlocks(noteId).toMutableList()
        if (data.isEmpty()) {
            db.insertBlock(Block(noteId = noteId, content = "", sortOrder = 0))
            data.addAll(db.loadBlocks(noteId))
            rv.postDelayed({ openEditDialog(0) }, 300)
        }
        adapter = BlockAdapter(data, this)
        rv.adapter = adapter

        setupUndoButtonAnimation()
        btnUndo.setOnClickListener { undoBlockDelete() }
    }

    private fun setupUndoButtonAnimation() {
        btnUndo.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(100).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(OvershootInterpolator(2f)).start()
            }
            false
        }
    }

    private fun openEditDialog(position: Int) {
        if (position !in adapter.blocks.indices) return
        val originalBlock = adapter.blocks[position]
        
        EditBlockDialog(this, originalBlock.content) { newText ->
            val sanitizedText = newText.replace("\r\n", "\n").trim('\n')
            if (sanitizedText == originalBlock.content) {
                adapter.notifyItemChanged(position)
                return@EditBlockDialog
            }
            if (sanitizedText.contains("\n")) {
                splitBlockIfNeeded(position, sanitizedText)
            } else {
                originalBlock.content = sanitizedText
                dbExecutor.execute { db.updateBlock(originalBlock) }
                adapter.notifyItemChanged(position)
            }
            saveNoteMeta()
        }.show()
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
        } else {
            adapter.notifyItemChanged(position)
        }
    }

    // ========== 接口回调 ==========
    override fun onTextClick(position: Int) {
        openEditDialog(position)
    }

    override fun onTextLongPress(position: Int) {
        // 长按直接弹出编辑，或者你可以改成其他逻辑
        openEditDialog(position)
    }

    override fun onTextDoubleTap(position: Int) {
        // 双击也弹出编辑
        openEditDialog(position)
    }

    override fun onBlockDelete(position: Int) {
        val b = adapter.blocks.getOrNull(position) ?: return
        val holder = rv.findViewHolderForAdapterPosition(position) as? BlockAdapter.VH
        
        val performDelete = {
            adapter.removeBlock(position)
            dbExecutor.execute { db.softDeleteBlock(b.id) }
            showUndo(b, position)
            saveNoteMeta()
        }
        if (holder != null) holder.animateOut { performDelete() } else performDelete()
    }

    override fun onBlockSwipeLeft(position: Int) {}
    // ==============================

    private fun showUndo(block: Block, pos: Int) {
        pendingUndoBlock = block
        pendingUndoPos = pos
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
        val pos = pendingUndoPos
        undoHandler.removeCallbacks(hideUndoRunnable)
        dbExecutor.execute { db.restoreBlock(b.id) }
        val safePos = pos.coerceIn(0, adapter.blocks.size)
        adapter.insertBlock(b.copy(isDeleted = false, deletedAt = null), safePos)
        pendingUndoBlock = null
        hideUndo(clear = false)
        saveNoteMeta()
        Toast.makeText(this, "已撤销", Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == 289 || code == 290) {
            if (event.repeatCount != 0) return true
            if (event.action == KeyEvent.ACTION_DOWN) {
                val now = SystemClock.uptimeMillis()
                if (now - lastKeyTime < 20L) return true
                lastKeyTime = now
                if (code == 289) rv.smoothScrollBy(0, -60) else rv.smoothScrollBy(0, 60)
                rv.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
