package com.example.wristnote

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class NoteListActivity : AppCompatActivity() {

    private lateinit var rv: RecyclerView
    private lateinit var adapter: NoteListAdapter
    private lateinit var db: WristnoteDbHelper
    private lateinit var emptyState: View
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView
    private lateinit var btnUndo: TextView
    private lateinit var btnAdd: View

    private var notes: MutableList<Note> = ArrayList()
    private var pendingUndo: Note? = null
    private var lastEditedNoteId: Long = -1L

    private val dbExecutor = Executors.newSingleThreadExecutor()
    private val undoHandler = Handler(Looper.getMainLooper())
    private val hideUndoRunnable = Runnable { hideUndo() }

    private var lastKeyTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_note_list)

        db = WristnoteDbHelper(this)
        rv = findViewById(R.id.noteRecycler)
        emptyState = findViewById(R.id.emptyState)
        undoBar = findViewById(R.id.noteUndoBar)
        undoText = findViewById(R.id.noteUndoText)
        btnUndo = findViewById(R.id.noteBtnUndo)
        btnAdd = findViewById(R.id.btnAddNote)

        rv.layoutManager = LinearLayoutManager(this)
        rv.itemAnimator = null
        rv.setHasFixedSize(true)
        adapter = NoteListAdapter(
            onDelete = { note -> handleDelete(note) },
            onEdit = { note -> openNote(note.id) }
        )
        rv.adapter = adapter

        // 新建笔记
        btnAdd.setOnClickListener {
            dbExecutor.execute {
                val id = db.createNote()
                runOnUiThread { openNote(id) }
            }
        }

        // 🌟 进入回收站（已新增）
        findViewById<View>(R.id.btnTrash).setOnClickListener {
            startActivity(Intent(this, TrashActivity::class.java))
        }

        btnUndo.setOnClickListener { undoDelete() }
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
    }

    override fun onResume() {
        super.onResume()
        reloadNotes()
    }

    override fun onDestroy() {
        super.onDestroy()
        undoHandler.removeCallbacksAndMessages(null)
        dbExecutor.shutdown()
    }

    private fun reloadNotes() {
        dbExecutor.execute {
            val allNotes = db.loadNotesActive()
            val validNotes = ArrayList<Note>()
            
            // 过滤掉没有任何内容的空笔记，并删除它们
            for (note in allNotes) {
                val blocks = db.loadBlocks(note.id)
                if (blocks.any { it.content.isNotBlank() }) {
                    validNotes.add(note)
                } else {
                    db.deleteNoteAndBlocks(note.id)
                }
            }
            
            runOnUiThread {
                notes = validNotes.toMutableList()
                adapter.submitList(buildNoteItems(notes, lastEditedNoteId))
                emptyState.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun openNote(noteId: Long) {
        lastEditedNoteId = noteId
        startActivity(Intent(this, MainActivity::class.java).putExtra("noteId", noteId))
    }

    private fun handleDelete(note: Note) {
        val items = adapter.currentList
        val idx = items.indexOfFirst { it is NoteListItem.Row && it.note.id == note.id }
        if (idx == -1) { performDelete(note); return }
        val holder = rv.findViewHolderForAdapterPosition(idx)
        if (holder is NoteListAdapter.RowVH) holder.animateOut { performDelete(note) } else performDelete(note)
    }

    private fun performDelete(note: Note) {
        notes.removeAll { it.id == note.id }
        adapter.submitList(buildNoteItems(notes, lastEditedNoteId))
        emptyState.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
        dbExecutor.execute { db.softDeleteNote(note.id) }
        showUndo(note)
    }

    private fun showUndo(note: Note) {
        pendingUndo = note
        undoText.text = "已删除「${note.title.ifBlank { "无标题" }}」"
        undoBar.visibility = View.VISIBLE
        undoBar.alpha = 0f
        undoBar.animate().alpha(1f).setDuration(150).start()
        undoHandler.removeCallbacks(hideUndoRunnable)
        undoHandler.postDelayed(hideUndoRunnable, 5000L)
    }

    private fun hideUndo() {
        undoBar.animate().alpha(0f).setDuration(150).withEndAction {
            undoBar.visibility = View.GONE
            pendingUndo = null
        }.start()
    }

    private fun undoDelete() {
        val n = pendingUndo ?: return
        undoHandler.removeCallbacks(hideUndoRunnable)
        dbExecutor.execute { db.restoreNote(n.id) }
        notes.add(n)
        notes.sortByDescending { it.updatedAt }
        adapter.submitList(buildNoteItems(notes, lastEditedNoteId))
        emptyState.visibility = View.GONE
        pendingUndo = null
        hideUndo()
        Toast.makeText(this, "已撤销", Toast.LENGTH_SHORT).show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == 289 || code == 290) {
            if (event.repeatCount != 0) return true
            if (event.action == KeyEvent.ACTION_DOWN) {
                val now = SystemClock.uptimeMillis()
                if (now - lastKeyTime < 80L) return true
                lastKeyTime = now
                rv.scrollBy(0, if (code == 289) -200 else 200)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.y < 30f) return true
        return super.dispatchTouchEvent(ev)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (undoBar.visibility == View.VISIBLE) hideUndo() else super.onBackPressed()
    }
}
