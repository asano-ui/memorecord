package com.memorec.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

object MemoType {
    const val TEXT = "TEXT"
    const val VOICE = "VOICE"
    const val PHOTO = "PHOTO"
}

data class Memo(
    val id: Long = 0,
    val type: String,
    val text: String = "",
    val path: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 0
)

class MemoDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "memos.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE memos (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "type TEXT NOT NULL, " +
                "text TEXT NOT NULL DEFAULT '', " +
                "path TEXT, " +
                "created_at INTEGER NOT NULL, " +
                "duration_ms INTEGER NOT NULL DEFAULT 0)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future phases add columns here (tags, location, reminder…)
    }

    fun insert(m: Memo): Memo {
        val v = ContentValues().apply {
            put("type", m.type)
            put("text", m.text)
            put("path", m.path)
            put("created_at", m.createdAt)
            put("duration_ms", m.durationMs)
        }
        val id = writableDatabase.insert("memos", null, v)
        return m.copy(id = id)
    }

    fun all(): List<Memo> {
        val out = mutableListOf<Memo>()
        readableDatabase.rawQuery(
            "SELECT id, type, text, path, created_at, duration_ms FROM memos ORDER BY created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += Memo(
                    id = c.getLong(0),
                    type = c.getString(1),
                    text = c.getString(2) ?: "",
                    path = if (c.isNull(3)) null else c.getString(3),
                    createdAt = c.getLong(4),
                    durationMs = c.getLong(5)
                )
            }
        }
        return out
    }

    fun delete(m: Memo) {
        writableDatabase.delete("memos", "id=?", arrayOf(m.id.toString()))
        m.path?.let { File(it).delete() }
    }

    companion object {
        fun memoDir(ctx: Context): File = File(ctx.filesDir, "memos").apply { mkdirs() }
    }
}
