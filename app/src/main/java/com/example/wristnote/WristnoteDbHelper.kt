package com.example.wristnote

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class WristnoteDbHelper(context: Context) : SQLiteOpenHelper(context, "wristnote.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE notes(
               id INTEGER PRIMARY KEY AUTOINCREMENT,
               title TEXT NOT NULL DEFAULT '新笔记',
               preview TEXT NOT NULL DEFAULT '',
               createdAt INTEGER NOT NULL,
               updatedAt INTEGER NOT NULL,
               isDeleted INTEGER NOT NULL DEFAULT 0,
               deletedAt INTEGER)"""
        )
        db.execSQL(
            """CREATE TABLE blocks(
               id TEXT PRIMARY KEY,
               noteId INTEGER NOT NULL,
               content TEXT NOT NULL,
               isStruck INTEGER NOT NULL DEFAULT 0,
               sortOrder INTEGER NOT NULL DEFAULT 0,
               type TEXT NOT NULL DEFAULT 'text',
               isDeleted INTEGER NOT NULL DEFAULT 0,
               deletedAt INTEGER)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 3) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS notes(
                   id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL DEFAULT '新笔记', preview TEXT NOT NULL DEFAULT '',
                   createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER)"""
            )
            val hasNoteId = db.rawQuery("PRAGMA table_info(blocks)", null).use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(1) == "noteId") { found = true; break }
                found
            }
            if (!hasNoteId) db.execSQL("ALTER TABLE blocks ADD COLUMN noteId INTEGER NOT NULL DEFAULT 0")
            val orphan = db.rawQuery("SELECT COUNT(*) FROM blocks WHERE noteId IS NULL OR noteId<=0", null).use { c -> c.moveToFirst(); c.getInt(0) }
            if (orphan > 0) {
                val now = System.currentTimeMillis()
                val cv = ContentValues().apply { put("title", "我的笔记"); put("preview", ""); put("createdAt", now); put("updatedAt", now) }
                val defId = db.insert("notes", null, cv)
                db.execSQL("UPDATE blocks SET noteId=$defId WHERE noteId IS NULL OR noteId<=0")
            }
        }
    }

    private fun cursorToNote(c: Cursor): Note {
        val da = c.getColumnIndexOrThrow("deletedAt")
        return Note(
            id = c.getLong(c.getColumnIndexOrThrow("id")), title = c.getString(c.getColumnIndexOrThrow("title")),
            preview = c.getString(c.getColumnIndexOrThrow("preview")), createdAt = c.getLong(c.getColumnIndexOrThrow("createdAt")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updatedAt")), isDeleted = c.getInt(c.getColumnIndexOrThrow("isDeleted")) == 1,
            deletedAt = if (c.isNull(da)) null else c.getLong(da)
        )
    }

    fun loadNotesActive(): List<Note> {
        val list = ArrayList<Note>()
        readableDatabase.rawQuery("SELECT * FROM notes WHERE isDeleted=0 ORDER BY updatedAt DESC", null).use { c ->
            while (c.moveToNext()) list.add(cursorToNote(c))
        }
        return list
    }

    fun loadNote(id: Long): Note? {
        readableDatabase.rawQuery("SELECT * FROM notes WHERE id=? AND isDeleted=0", arrayOf(id.toString())).use { c ->
            return if (c.moveToNext()) cursorToNote(c) else null
        }
    }

    fun createNote(title: String = "新笔记"): Long {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply { put("title", title); put("preview", ""); put("createdAt", now); put("updatedAt", now) }
        return writableDatabase.insert("notes", null, cv)
    }

    fun updateNoteMeta(id: Long, title: String, preview: String, updatedAt: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("title", title); put("preview", preview); put("updatedAt", updatedAt) }
        writableDatabase.update("notes", cv, "id=?", arrayOf(id.toString()))
    }

    fun softDeleteNote(id: Long) {
        val cv = ContentValues().apply { put("isDeleted", 1); put("deletedAt", System.currentTimeMillis()) }
        writableDatabase.update("notes", cv, "id=?", arrayOf(id.toString()))
    }

    fun restoreNote(id: Long) {
        val cv = ContentValues().apply { put("isDeleted", 0); putNull("deletedAt") }
        writableDatabase.update("notes", cv, "id=?", arrayOf(id.toString()))
    }

    // 清理超过 30 天的已删除数据
    fun purgeExpiredTrash() {
        val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        writableDatabase.delete("notes", "isDeleted=1 AND deletedAt < ?", arrayOf(thirtyDaysAgo.toString()))
        writableDatabase.execSQL("DELETE FROM blocks WHERE noteId NOT IN (SELECT id FROM notes)")
    }

    fun loadDeletedNotes(): List<Note> {
        purgeExpiredTrash()
        val list = ArrayList<Note>()
        readableDatabase.rawQuery("SELECT * FROM notes WHERE isDeleted=1 ORDER BY deletedAt DESC", null).use { c ->
            while (c.moveToNext()) list.add(cursorToNote(c))
        }
        return list
    }

    fun permanentlyDeleteNote(id: Long) {
        writableDatabase.delete("notes", "id=?", arrayOf(id.toString()))
        writableDatabase.delete("blocks", "noteId=?", arrayOf(id.toString()))
    }
    
    fun clearTrash() {
        writableDatabase.delete("notes", "isDeleted=1", null)
        writableDatabase.execSQL("DELETE FROM blocks WHERE noteId NOT IN (SELECT id FROM notes)")
    }

    private fun cursorToBlock(c: Cursor): Block {
        val da = c.getColumnIndexOrThrow("deletedAt")
        return Block(
            id = c.getString(c.getColumnIndexOrThrow("id")), noteId = c.getLong(c.getColumnIndexOrThrow("noteId")),
            content = c.getString(c.getColumnIndexOrThrow("content")), isStruck = c.getInt(c.getColumnIndexOrThrow("isStruck")) == 1,
            sortOrder = c.getInt(c.getColumnIndexOrThrow("sortOrder")), type = c.getString(c.getColumnIndexOrThrow("type")),
            isDeleted = c.getInt(c.getColumnIndexOrThrow("isDeleted")) == 1, deletedAt = if (c.isNull(da)) null else c.getLong(da)
        )
    }

    fun loadBlocks(noteId: Long): List<Block> {
        val list = ArrayList<Block>()
        readableDatabase.rawQuery("SELECT * FROM blocks WHERE noteId=? AND isDeleted=0 ORDER BY sortOrder ASC", arrayOf(noteId.toString())).use { c ->
            while (c.moveToNext()) list.add(cursorToBlock(c))
        }
        return list
    }

    fun insertBlock(b: Block) {
        val cv = ContentValues().apply {
            put("id", b.id); put("noteId", b.noteId); put("content", b.content)
            put("isStruck", if (b.isStruck) 1 else 0); put("sortOrder", b.sortOrder); put("type", b.type)
            put("isDeleted", 0); putNull("deletedAt")
        }
        writableDatabase.insertWithOnConflict("blocks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateBlock(b: Block) {
        val cv = ContentValues().apply { put("content", b.content); put("isStruck", if (b.isStruck) 1 else 0) }
        writableDatabase.update("blocks", cv, "id=?", arrayOf(b.id))
    }

    fun softDeleteBlock(id: String) {
        val cv = ContentValues().apply { put("isDeleted", 1); put("deletedAt", System.currentTimeMillis()) }
        writableDatabase.update("blocks", cv, "id=?", arrayOf(id))
    }

    fun restoreBlock(id: String) {
        val cv = ContentValues().apply { put("isDeleted", 0); putNull("deletedAt") }
        writableDatabase.update("blocks", cv, "id=?", arrayOf(id))
    }

    fun updateBlockSortOrders(list: List<Block>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement("UPDATE blocks SET sortOrder=? WHERE id=?")
            list.forEachIndexed { i, b ->
                stmt.bindLong(1, i.toLong())
                stmt.bindString(2, b.id)
                stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteNoteAndBlocks(noteId: Long) {
        writableDatabase.delete("notes", "id=?", arrayOf(noteId.toString()))
        writableDatabase.delete("blocks", "noteId=?", arrayOf(noteId.toString()))
    }
}
