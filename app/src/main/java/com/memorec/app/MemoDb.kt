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
    const val CHECK = "CHECK"
    /** Money moved between two wallets (not income, not spending). */
    const val TRANSFER = "TRANSFER"

    fun label(t: String) = when (t) {
        VOICE -> "Voice"
        PHOTO -> "Photo"
        VIDEO -> "Video"
        JOB -> "Job"
        PROOF -> "Proof"
        TRIP -> "Trip"
        CHECK -> "Checklist"
        TRANSFER -> "Transfer"
        else -> "Text"
    }

    fun color(t: String) = when (t) {
        VOICE -> R.color.type_voice
        PHOTO -> R.color.type_photo
        VIDEO -> R.color.type_video
        JOB -> R.color.type_job
        PROOF -> R.color.type_proof
        TRIP -> R.color.type_trip
        CHECK -> R.color.type_photo
        TRANSFER -> R.color.type_trip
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
    val dueAt: Long = 0,
    /** Wallet name ("" = none). */
    val wallet: String = "",
    /** "" | daily | weekly | monthly | yearly */
    val repeat: String = "",
    /** In trash since this time (0 = not deleted). */
    val deletedAt: Long = 0,
    /** Place reminder: {"lat":..,"lng":..,"r":200,"name":".."} or "". */
    val geo: String = "",
    /** Marked as a to-do (memos with a due date count as tasks too). */
    val task: Boolean = false,
    /** When it was ticked done (0 = not done). */
    val doneAt: Long = 0,
    /** 0 normal, 1 urgent. */
    val priority: Int = 0,
    /** Your own order from drag-and-drop (0 = none). */
    val sort: Long = 0,
    val project: String = "",
    /** Phone calendar event id (0 = none). */
    val calEvent: Long = 0,
    /** Sync person who made it ("" = this phone's person, filled in at sync). */
    val owner: String = "",
    /** Never shared with the partner. */
    val onlyMe: Boolean = false,
    /** Sync person this task is given to ("" = nobody). */
    val assignee: String = ""
) {
    /** A to-do: marked as task, or has a date and isn't a money entry. */
    val isTask get() = task || (dueAt > 0 && amount == null && type != MemoType.TRANSFER)
    val done get() = doneAt > 0
    val overdue get() = isTask && !done && dueAt in 1 until System.currentTimeMillis()
    /** When the memo shows up in lists and the calendar. */
    val shownAt get() = if (dueAt > 0) dueAt else createdAt
    val hasLocation get() = lat != null && lng != null
    val income get() = if (flow > 0) amount ?: 0.0 else 0.0
    val expense get() = if (flow < 0) amount ?: 0.0 else 0.0
}

class MemoDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "memos.db", null, 8) {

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
                "due_at INTEGER NOT NULL DEFAULT 0, " +
                "wallet TEXT NOT NULL DEFAULT '', repeat TEXT NOT NULL DEFAULT '', " +
                "deleted_at INTEGER NOT NULL DEFAULT 0, geo TEXT NOT NULL DEFAULT '', " +
                "task INTEGER NOT NULL DEFAULT 0, done_at INTEGER NOT NULL DEFAULT 0, priority INTEGER NOT NULL DEFAULT 0, " +
                "sort INTEGER NOT NULL DEFAULT 0, project TEXT NOT NULL DEFAULT '', cal_event INTEGER NOT NULL DEFAULT 0)"
        )
        createV3Tables(db)
        createV5Tables(db)
        setupSync(db)
        setupShare(db)
    }

    /** v8: sharing with a partner. */
    private fun setupShare(db: SQLiteDatabase) {
        fun cols(t: String): Set<String> { val s = mutableSetOf<String>(); db.rawQuery("PRAGMA table_info($t)", null).use { c -> while (c.moveToNext()) s += c.getString(1) }; return s }
        val m = cols("memos")
        if ("owner" !in m) db.execSQL("ALTER TABLE memos ADD COLUMN owner TEXT NOT NULL DEFAULT ''")
        if ("only_me" !in m) db.execSQL("ALTER TABLE memos ADD COLUMN only_me INTEGER NOT NULL DEFAULT 0")
        if ("assignee" !in m) db.execSQL("ALTER TABLE memos ADD COLUMN assignee TEXT NOT NULL DEFAULT ''")
        val g = cols("goals")
        if ("owner" !in g) db.execSQL("ALTER TABLE goals ADD COLUMN owner TEXT NOT NULL DEFAULT ''")
        if ("shared" !in g) db.execSQL("ALTER TABLE goals ADD COLUMN shared INTEGER NOT NULL DEFAULT 0")
        if ("contrib" !in g) db.execSQL("ALTER TABLE goals ADD COLUMN contrib TEXT NOT NULL DEFAULT ''")
    }

    /** v7: every synced row gets a uid + updated_at (kept by triggers), deletes leave a tombstone. */
    private fun setupSync(db: SQLiteDatabase) {
        val now = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"
        db.execSQL("CREATE TABLE IF NOT EXISTS tombstones (tbl TEXT NOT NULL, uid TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(tbl, uid))")
        for (t in SYNC_TABLES) {
            val cols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info($t)", null).use { c -> while (c.moveToNext()) cols += c.getString(1) }
            if ("uid" !in cols) db.execSQL("ALTER TABLE $t ADD COLUMN uid TEXT")
            if ("updated_at" !in cols) db.execSQL("ALTER TABLE $t ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE $t SET uid=lower(hex(randomblob(16))), updated_at=$now WHERE uid IS NULL OR uid=''")
            db.execSQL("CREATE INDEX IF NOT EXISTS ${t}_uid ON $t(uid)")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ${t}_sync_ins AFTER INSERT ON $t WHEN NEW.uid IS NULL OR NEW.uid='' " +
                "BEGIN UPDATE $t SET uid=lower(hex(randomblob(16))), updated_at=$now WHERE id=NEW.id; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ${t}_sync_upd AFTER UPDATE ON $t WHEN NEW.updated_at = OLD.updated_at " +
                "BEGIN UPDATE $t SET updated_at=$now WHERE id=NEW.id; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ${t}_sync_del AFTER DELETE ON $t WHEN OLD.uid IS NOT NULL " +
                "BEGIN INSERT OR REPLACE INTO tombstones(tbl, uid, at) VALUES('$t', OLD.uid, $now); END")
        }
    }

    private fun createV5Tables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS wallets (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
            "emoji TEXT NOT NULL DEFAULT '', opening REAL NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS goals (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
            "emoji TEXT NOT NULL DEFAULT '', target REAL NOT NULL, saved REAL NOT NULL DEFAULT 0, " +
            "deadline INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS debts (id INTEGER PRIMARY KEY AUTOINCREMENT, person TEXT NOT NULL, " +
            "amount REAL NOT NULL, dir INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '', due_at INTEGER NOT NULL DEFAULT 0, " +
            "settled INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, phone TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE IF NOT EXISTS presets (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL, " +
            "amount REAL NOT NULL, tag TEXT NOT NULL DEFAULT '', wallet TEXT NOT NULL DEFAULT '', sort INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS words (word TEXT NOT NULL, tag TEXT NOT NULL, n INTEGER NOT NULL DEFAULT 1, " +
            "PRIMARY KEY(word, tag))")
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
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE memos ADD COLUMN wallet TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN repeat TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN deleted_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN geo TEXT NOT NULL DEFAULT ''")
            createV5Tables(db)
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE memos ADD COLUMN task INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN done_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN sort INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN project TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN cal_event INTEGER NOT NULL DEFAULT 0")
            // old reminders from before yesterday count as done, so the overdue list starts clean
            db.execSQL("UPDATE memos SET done_at=due_at WHERE due_at>0 AND amount IS NULL AND due_at<?",
                arrayOf<Any>(System.currentTimeMillis() - 86_400_000L))
        }
        if (oldVersion < 7) setupSync(db)
        if (oldVersion < 8) setupShare(db)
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
        put("wallet", m.wallet)
        put("repeat", m.repeat)
        put("deleted_at", m.deletedAt)
        put("geo", m.geo)
        put("task", if (m.task) 1 else 0)
        put("done_at", m.doneAt)
        put("priority", m.priority)
        put("sort", m.sort)
        put("project", m.project)
        put("cal_event", m.calEvent)
        put("owner", m.owner)
        put("only_me", if (m.onlyMe) 1 else 0)
        put("assignee", m.assignee)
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
        dueAt = c.getLong(15),
        wallet = c.getString(16) ?: "",
        repeat = c.getString(17) ?: "",
        deletedAt = c.getLong(18),
        geo = c.getString(19) ?: "",
        task = c.getInt(20) == 1,
        doneAt = c.getLong(21),
        priority = c.getInt(22),
        sort = c.getLong(23),
        project = c.getString(24) ?: "",
        calEvent = c.getLong(25),
        owner = c.getString(26) ?: "",
        onlyMe = c.getInt(27) == 1,
        assignee = c.getString(28) ?: ""
    )

    /** Memos not in the trash, unless [trash] is true (then only trashed ones). */
    private fun query(where: String?, args: Array<String>?, order: String = "created_at DESC", trash: Boolean? = false): List<Memo> {
        val out = mutableListOf<Memo>()
        val live = when (trash) { true -> "deleted_at>0"; false -> "deleted_at=0"; null -> "1=1" }
        val sql = "SELECT id, type, text, path, created_at, duration_ms, tag, lat, lng, amount, remind_at, " +
            "pinned, extra, flow, distance_km, due_at, wallet, repeat, deleted_at, geo, task, done_at, priority, sort, project, cal_event, owner, only_me, assignee FROM memos WHERE $live" +
            (if (where != null) " AND ($where)" else "") + " ORDER BY $order"
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) out += read(c) }
        return out
    }

    private val shown = "(CASE WHEN due_at>0 THEN due_at ELSE created_at END)"

    /** Pinned first, then newest (by the day the memo belongs to). */
    fun all(): List<Memo> = query(null, null, "pinned DESC, $shown DESC")

    /** Finds the memo, in the trash too. */
    fun get(id: Long): Memo? = query("id=?", arrayOf(id.toString()), trash = null).firstOrNull()
        ?: query("id=?", arrayOf(id.toString()), trash = true).firstOrNull()

    fun trash(): List<Memo> = query(null, null, "deleted_at DESC", trash = true)

    fun withRepeat(): List<Memo> = query("repeat<>''", null, "$shown ASC")

    fun withGeo(): List<Memo> = query("geo<>''", null)

    /** Tasks (to-dos): marked, or dated non-money memos. */
    fun tasks(): List<Memo> = query("task=1 OR (due_at>0 AND amount IS NULL AND type<>'TRANSFER')", null, "$shown ASC")

    fun projects(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT project FROM memos WHERE project<>'' AND deleted_at=0 ORDER BY project COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    fun inProject(p: String): List<Memo> = query("project=?", arrayOf(p))

    fun withWallet(name: String): List<Memo> = query("wallet=? OR extra LIKE ?", arrayOf(name, "%\"to\":\"" + name.replace("\"", "") + "\"%"))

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
            "SELECT SUM(amount) FROM memos WHERE tag=? AND flow<0 AND deleted_at=0 AND " +
                "$shown>=CAST(? AS INTEGER) AND $shown<=" + System.currentTimeMillis(),
            arrayOf(tag, since.toString())
        ).use { c -> return if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 0.0 }
    }

    fun renameTag(old: String, new: String) {
        writableDatabase.execSQL("UPDATE memos SET tag=? WHERE tag=?", arrayOf(new, old))
        writableDatabase.execSQL("UPDATE places SET tag=? WHERE tag=?", arrayOf(new, old))
    }

    /** Deletes for good (file too). Use [toTrash] for the normal delete. */
    fun delete(m: Memo) {
        writableDatabase.delete("memos", "id=?", arrayOf(m.id.toString()))
        m.path?.let { File(it).delete() }
    }

    fun toTrash(m: Memo) {
        writableDatabase.execSQL("UPDATE memos SET deleted_at=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), m.id))
    }

    fun restore(m: Memo) {
        writableDatabase.execSQL("UPDATE memos SET deleted_at=0 WHERE id=?", arrayOf<Any>(m.id))
    }

    /** Removes trash older than 30 days. */
    fun purgeTrash(olderThanDays: Int = 30) {
        val cut = System.currentTimeMillis() - olderThanDays * 86_400_000L
        for (m in trash()) if (m.deletedAt < cut) delete(m)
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
        val SYNC_TABLES = listOf("memos", "categories", "wallets", "goals", "debts", "presets")
        fun memoDir(ctx: Context): File = File(ctx.filesDir, "memos").apply { mkdirs() }
    }
}
