package com.memorec.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import java.io.File

object MemoType {
    const val TEXT = "TEXT"
    const val VOICE = "VOICE"
    const val PHOTO = "PHOTO"
    const val VIDEO = "VIDEO"
    const val JOB = "JOB"
    const val PROOF = "PROOF"
    const val TRIP = "TRIP"

    fun label(t: String) = when (t) {
        VOICE -> "Voice"
        PHOTO -> "Photo"
        VIDEO -> "Video"
        JOB -> "Job"
        PROOF -> "Proof"
        TRIP -> "Trip"
        else -> "Text"
    }

    fun color(t: String) = when (t) {
        VOICE -> R.color.type_voice
        PHOTO -> R.color.type_photo
        VIDEO -> R.color.type_video
        JOB -> R.color.type_job
        PROOF -> R.color.type_proof
        TRIP -> R.color.type_trip
        else -> R.color.type_text
    }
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
    val remindAt: Long = 0,
    val pinned: Boolean = false,
    val extra: String = "",
    /** +1 income, -1 expense, 0 not money */
    val flow: Int = 0,
    val distanceKm: Double = 0.0,
    /** Day the memo belongs to when it has a reminder (it moves to that day). 0 = created day. */
    val dueAt: Long = 0
) {
    /** When the memo shows up in lists and the calendar. */
    val shownAt get() = if (dueAt > 0) dueAt else createdAt
    val hasLocation get() = lat != null && lng != null
    val income get() = if (flow > 0) amount ?: 0.0 else 0.0
    val expense get() = if (flow < 0) amount ?: 0.0 else 0.0
}

class MemoDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "memos.db", null, 4) {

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
                "remind_at INTEGER NOT NULL DEFAULT 0, " +
                "pinned INTEGER NOT NULL DEFAULT 0, " +
                "extra TEXT NOT NULL DEFAULT '', " +
                "flow INTEGER NOT NULL DEFAULT 0, " +
                "distance_km REAL NOT NULL DEFAULT 0, " +
                "due_at INTEGER NOT NULL DEFAULT 0)"
        )
        createV3Tables(db)
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS categories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, emoji TEXT NOT NULL DEFAULT '', " +
                "color INTEGER NOT NULL, kind INTEGER NOT NULL DEFAULT 0, budget REAL NOT NULL DEFAULT 0, " +
                "sort INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS places (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, lat REAL NOT NULL, lng REAL NOT NULL, " +
                "tag TEXT NOT NULL, at INTEGER NOT NULL)"
        )
        for (c in Categories.defaults()) db.insert("categories", null, catValues(c))
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE memos ADD COLUMN tag TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN lat REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN lng REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN amount REAL")
            db.execSQL("ALTER TABLE memos ADD COLUMN remind_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE memos ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN extra TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN flow INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN distance_km REAL NOT NULL DEFAULT 0")
            // older amounts were all spending (Money / Fuel / Car)
            db.execSQL("UPDATE memos SET flow=-1 WHERE amount IS NOT NULL")
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE memos ADD COLUMN due_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE memos SET due_at=remind_at WHERE remind_at>0")
        }
    }

    // ---------------- memos ----------------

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
        put("pinned", if (m.pinned) 1 else 0)
        put("extra", m.extra)
        put("flow", m.flow)
        put("distance_km", m.distanceKm)
        put("due_at", m.dueAt)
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
        remindAt = c.getLong(10),
        pinned = c.getInt(11) == 1,
        extra = c.getString(12) ?: "",
        flow = c.getInt(13),
        distanceKm = c.getDouble(14),
        dueAt = c.getLong(15)
    )

    private fun query(where: String?, args: Array<String>?, order: String = "created_at DESC"): List<Memo> {
        val out = mutableListOf<Memo>()
        val sql = "SELECT id, type, text, path, created_at, duration_ms, tag, lat, lng, amount, remind_at, " +
            "pinned, extra, flow, distance_km, due_at FROM memos" +
            (if (where != null) " WHERE $where" else "") + " ORDER BY $order"
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) out += read(c) }
        return out
    }

    private val shown = "(CASE WHEN due_at>0 THEN due_at ELSE created_at END)"

    /** Pinned first, then newest (by the day the memo belongs to). */
    fun all(): List<Memo> = query(null, null, "pinned DESC, $shown DESC")

    fun get(id: Long): Memo? = query("id=?", arrayOf(id.toString())).firstOrNull()

    fun since(time: Long): List<Memo> = query("created_at>=?", arrayOf(time.toString()))

    /** Memos that belong to this time range (reminder day if set, else created day). */
    fun between(from: Long, to: Long): List<Memo> =
        query("$shown>=CAST(? AS INTEGER) AND $shown<CAST(? AS INTEGER)", arrayOf(from.toString(), to.toString()), "$shown DESC")

    fun withReminders(after: Long): List<Memo> = query("remind_at>?", arrayOf(after.toString()))

    fun latest(): Memo? = query(null, null).firstOrNull()

    fun exists(createdAt: Long, type: String): Boolean =
        query("created_at=? AND type=?", arrayOf(createdAt.toString(), type)).isNotEmpty()

    fun spent(tag: String, since: Long): Double {
        readableDatabase.rawQuery(
            "SELECT SUM(amount) FROM memos WHERE tag=? AND flow<0 AND created_at>=?",
            arrayOf(tag, since.toString())
        ).use { c -> return if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 0.0 }
    }

    fun renameTag(old: String, new: String) {
        writableDatabase.execSQL("UPDATE memos SET tag=? WHERE tag=?", arrayOf(new, old))
        writableDatabase.execSQL("UPDATE places SET tag=? WHERE tag=?", arrayOf(new, old))
    }

    fun delete(m: Memo) {
        writableDatabase.delete("memos", "id=?", arrayOf(m.id.toString()))
        m.path?.let { File(it).delete() }
    }

    // ---------------- categories ----------------

    private fun catValues(c: Category) = ContentValues().apply {
        put("name", c.name)
        put("emoji", c.emoji)
        put("color", c.color)
        put("kind", c.kind)
        put("budget", c.budget)
        put("sort", c.sort)
    }

    fun categories(): List<Category> {
        val out = mutableListOf<Category>()
        readableDatabase.rawQuery(
            "SELECT id, name, emoji, color, kind, budget, sort FROM categories ORDER BY sort, id", null
        ).use { c ->
            while (c.moveToNext()) out += Category(
                c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getInt(3), c.getInt(4), c.getDouble(5), c.getInt(6)
            )
        }
        return out
    }

    fun insertCategory(c: Category): Long = writableDatabase.insert("categories", null, catValues(c))

    fun updateCategory(c: Category) {
        writableDatabase.update("categories", catValues(c), "id=?", arrayOf(c.id.toString()))
    }

    fun deleteCategory(c: Category) {
        writableDatabase.delete("categories", "id=?", arrayOf(c.id.toString()))
    }

    fun saveOrder(list: List<Category>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            list.forEachIndexed { i, c ->
                db.execSQL("UPDATE categories SET sort=? WHERE id=?", arrayOf<Any>(i, c.id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------- learned places (auto-category) ----------------

    fun addPlace(lat: Double, lng: Double, tag: String) {
        val v = ContentValues().apply {
            put("lat", lat); put("lng", lng); put("tag", tag); put("at", System.currentTimeMillis())
        }
        writableDatabase.insert("places", null, v)
        writableDatabase.execSQL(
            "DELETE FROM places WHERE id NOT IN (SELECT id FROM places ORDER BY at DESC LIMIT 600)"
        )
    }

    /** Most-used category within [radiusM] of this spot, if any. */
    fun nearestTag(lat: Double, lng: Double, radiusM: Float = 150f): String? {
        val counts = HashMap<String, Int>()
        val d = FloatArray(1)
        readableDatabase.rawQuery("SELECT lat, lng, tag FROM places", null).use { c ->
            while (c.moveToNext()) {
                Location.distanceBetween(lat, lng, c.getDouble(0), c.getDouble(1), d)
                if (d[0] <= radiusM) counts[c.getString(2)] = (counts[c.getString(2)] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key
    }

    companion object {
        fun memoDir(ctx: Context): File = File(ctx.filesDir, "memos").apply { mkdirs() }
    }
}
