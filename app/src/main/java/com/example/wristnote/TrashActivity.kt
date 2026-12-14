package com.example.wristnote

import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class TrashActivity : AppCompatActivity() {

    private lateinit var db: WristnoteDbHelper
    private lateinit var rv: RecyclerView
    private lateinit var tvEmpty: View
    private lateinit var adapter: TrashAdapter
    private val notes = mutableListOf<Note>()
    private val dbExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trash)
        db = WristnoteDbHelper(this)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnClearAll).setOnClickListener { clearAll() }

        rv = findViewById(R.id.rvTrash)
        tvEmpty = findViewById(R.id.tvEmpty)

        rv.layoutManager = LinearLayoutManager(this)
        rv.itemAnimator = DefaultItemAnimator().apply { removeDuration = 300; addDuration = 300 }
        adapter = TrashAdapter()
        rv.adapter = adapter

        loadData()
    }

    private fun loadData() {
        dbExecutor.execute {
            val list = db.loadDeletedNotes()
            runOnUiThread {
                notes.clear()
                notes.addAll(list)
                adapter.notifyDataSetChanged()
                updateEmptyState()
            }
        }
    }

    private fun updateEmptyState() {
        tvEmpty.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun restoreNote(position: Int) {
        if (position !in notes.indices) return
        val note = notes[position]
        dbExecutor.execute { db.restoreNote(note.id) }
        notes.removeAt(position)
        adapter.notifyItemRemoved(position)
        updateEmptyState()
        Toast.makeText(this, "已恢复", Toast.LENGTH_SHORT).show()
    }

    private fun clearAll() {
        if (notes.isEmpty()) return
        dbExecutor.execute {
            db.clearTrash()
            runOnUiThread {
                val size = notes.size
                notes.clear()
                adapter.notifyItemRangeRemoved(0, size)
                updateEmptyState()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dbExecutor.shutdown()
    }

    private inner class TrashAdapter : RecyclerView.Adapter<TrashAdapter.VH>() {
        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.tvTitle)
            val time: TextView = view.findViewById(R.id.tvTime)
            val btnRestore: FrameLayout = view.findViewById(R.id.btnRestore)
            val card: View = view.findViewById(R.id.cardContainer)

            init {
                btnRestore.setOnTouchListener { v, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.8f).scaleY(0.8f).setDuration(100).start()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(OvershootInterpolator(2f)).start()
                    }
                    false
                }
                btnRestore.setOnClickListener { restoreNote(bindingAdapterPosition) }
                card.setOnClickListener { restoreNote(bindingAdapterPosition) }
            }

            fun bind(note: Note) {
                title.text = note.title.ifBlank { "无标题" }
                val deletedTime = note.deletedAt ?: System.currentTimeMillis()
                val daysPassed = ((System.currentTimeMillis() - deletedTime) / (1000 * 60 * 60 * 24L)).toInt()
                val remainingDays = (30 - daysPassed).coerceAtLeast(0)
                time.text = if (remainingDays == 0) "即将彻底删除" else "${remainingDays} 天后彻底删除"
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_trash_note, parent, false))
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(notes[position])
        }

        override fun getItemCount() = notes.size
    }
}
