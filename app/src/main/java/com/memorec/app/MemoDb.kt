package com.memorec.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

object MemoType {
    const val TEXT = "TEXT"
    const val VOICE = "VOICE"
    const val PHOTO = "PHOTO"
    const val VIDEO = "VIDEO"
}

data class Memo(
    val id: Long = 0,
    val type: String,
    val text: String = "",
    val path: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 0,
    val tag: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val amount: Double? = null,
    val remindAt: Long = 0
) {
    val hasLocation get() = lat != null && lng != null
}

class MemoDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "memos.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE memos (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "type TEXT NOT NULL, " +
                "text TEXT NOT NULL DEFAULT '', " +
                "path TEXT, " +
                "created_at INTEGER NOT NULL, " +
                "duration_ms INTEGER NOT NULL DEFAULT 0, " +
                "tag TEXT NOT NULL DEFAULT '', " +
                "lat REAL, lng REAL, amount REAL, " +
                "remind_at INTEGER NOT NULL DEFAULT 0)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE memos ADD COLUMN tag TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN lat REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN lng REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN amount REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN remind_at INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun values(m: Memo) = ContentValues().apply {
        put("type", m.type)
        put("text", m.text)
        put("path", m.path)
        put("created_at", m.createdAt)
        put("duration_ms", m.durationMs)
        put("tag", m.tag)
        put("lat", m.lat)
        put("lng", m.lng)
        put("amount", m.amount)
        put("remind_at", m.remindAt)
    }

    fun insert(m: Memo): Memo {
        val id = writableDatabase.insert("memos", null, values(m))
        return m.copy(id = id)
    }

    fun update(m: Memo) {
        writableDatabase.update("memos", values(m), "id=?", arrayOf(m.id.toString()))
    }

    private fun read(c: Cursor): Memo = Memo(
        id = c.getLong(0),
        type = c.getString(1),
        text = c.getString(2) ?: "",
        path = if (c.isNull(3)) null else c.getString(3),
        createdAt = c.getLong(4),
        durationMs = c.getLong(5),
        tag = c.getString(6) ?: "",
        lat = if (c.isNull(7)) null else c.getDouble(7),
        lng = if (c.isNull(8)) null else c.getDouble(8),
        amount = if (c.isNull(9)) null else c.getDouble(9),
        remindAt = c.getLong(10)
    )

    private fun query(where: String?, args: Array<String>?, order: String = "created_at DESC"): List<Memo> {
        val out = mutableListOf<Memo>()
        val sql = "SELECT id, type, text, path, created_at, duration_ms, tag, lat, lng, amount, remind_at " +
            "FROM memos" + (if (where != null) " WHERE $where" else "") + " ORDER BY $order"
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) out += read(c) }
        return out
    }

    fun all(): List<Memo> = query(null, null)

    fun get(id: Long): Memo? = query("id=?", arrayOf(id.toString())).firstOrNull()

    fun since(time: Long): List<Memo> = query("created_at>=?", arrayOf(time.toString()))

    fun withReminders(after: Long): List<Memo> = query("remind_at>?", arrayOf(after.toString()))

    fun exists(createdAt: Long, type: String): Boolean =
        query("created_at=? AND type=?", arrayOf(createdAt.toString(), type)).isNotEmpty()

    fun delete(m: Memo) {
        writableDatabase.delete("memos", "id=?", arrayOf(m.id.toString()))
        m.path?.let { File(it).delete() }
    }

    companion object {
        fun memoDir(ctx: Context): File = File(ctx.filesDir, "memos").apply { mkdirs() }
    }
}
