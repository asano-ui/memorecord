package com.memorec.app

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Sync between phones through one shared folder (e.g. a Google Drive folder picked on every phone).
 *
 * Each phone writes  state-<device>.json  (all its rows with uid + updated_at, deletes, settings),
 * media go to  files/ , the secret vault (still encrypted) to  vault.zip .
 * On every sync a phone reads the other phones' state files and keeps the newest copy of each row.
 */
object Sync {
    private const val WORK = "memo_sync"
    private const val WORK_NOW = "memo_sync_now"
    private const val KEEP_TOMBS = 90L * 86_400_000L

    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    const val NO_ACCESS = "NO_ACCESS"

    fun hasAccess(c: Context, tree: Uri? = folder(c)): Boolean {
        if (tree == null) return false
        return c.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }
    }

    /** Plain words for the last error (no raw Android text). */
    fun errorText(c: Context): String {
        val e = lastError(c)
        return when {
            e.isBlank() -> ""
            e == NO_ACCESS || e.contains("Permission Denial") || e.contains("SecurityException") ->
                "Memo Rec lost access to the sync folder. Tap \"Reconnect folder\" and pick the same folder again."
            e.contains("Unable to resolve host") || e.contains("timeout", true) || e.contains("network", true) -> "No internet — it will try again."
            else -> e.take(120)
        }
    }

    fun lostAccess(c: Context) = lastError(c).let { it == NO_ACCESS || it.contains("Permission Denial") || it.contains("SecurityException") }

    fun folder(c: Context): Uri? = p(c).getString("sync_tree", null)?.let { Uri.parse(it) }
    fun on(c: Context) = folder(c) != null && p(c).getBoolean("sync_on", true)
    fun last(c: Context) = p(c).getLong("sync_last", 0)
    fun lastError(c: Context) = p(c).getString("sync_error", "") ?: ""
    fun devices(c: Context) = p(c).getString("sync_devices", "") ?: ""

    fun deviceId(c: Context): String = p(c).getString("device_id", null) ?: UUID.randomUUID().toString().replace("-", "").take(16).also {
        p(c).edit().putString("device_id", it).apply()
    }

    fun setFolder(c: Context, uri: Uri?) {
        p(c).edit().apply { if (uri == null) remove("sync_tree") else putString("sync_tree", uri.toString()) }.putString("sync_error", "").apply()
        schedule(c)
        if (uri != null) now(c)
    }

    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        if (!on(c)) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Sync soon (app opened, something changed). */
    fun now(c: Context) {
        if (!on(c)) return
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /** On app open, at most every 2 minutes. */
    fun onOpen(c: Context) {
        if (System.currentTimeMillis() - last(c) > 120_000) now(c)
    }

    // ---------------- settings change tracking ----------------

    private val SKIP_PREFIX = listOf("sync_", "backup_", "device_", "ai_key", "ai_history", "crash", "recent_touch", "focus_",
        "cal_id", "bubble_on", "pay_reader", "location", "wake_word", "glass_v5", "fails", "pending", "secret_unlocked", "app_lock")

    private fun synced(key: String) = SKIP_PREFIX.none { key.startsWith(it) }

    @Volatile private var applying = false

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (!applying && key != null && synced(key)) sp.edit().putLong("sync_settings_mtime", System.currentTimeMillis()).apply()
    }

    fun watchSettings(c: Context) = p(c).registerOnSharedPreferenceChangeListener(listener)

    // ---------------- folder helpers (Storage Access Framework) ----------------

    private class Folder(val c: Context, val tree: Uri, val docId: String) {
        data class Doc(val id: String, val name: String, val dir: Boolean, val size: Long)

        fun list(): List<Doc> {
            val out = mutableListOf<Doc>()
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            c.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cur ->
                while (cur.moveToNext()) out += Doc(cur.getString(0), cur.getString(1) ?: "", cur.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    if (cur.isNull(3)) -1 else cur.getLong(3))
            }
            return out
        }

        fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

        fun sub(name: String, kids: List<Doc> = list()): Folder {
            val id = kids.firstOrNull { it.dir && it.name == name }?.id
                ?: DocumentsContract.createDocument(c.contentResolver, uri(docId), DocumentsContract.Document.MIME_TYPE_DIR, name)
                    ?.let { DocumentsContract.getDocumentId(it) }
                ?: throw IllegalStateException("Can't create folder $name")
            return Folder(c, tree, id)
        }

        fun read(id: String): InputStream = c.contentResolver.openInputStream(uri(id)) ?: throw IllegalStateException("Can't read")

        fun write(name: String, mime: String, kids: List<Doc>, body: (OutputStream) -> Unit) {
            val old = kids.firstOrNull { !it.dir && it.name == name }
            if (old != null) {
                try {
                    c.contentResolver.openOutputStream(uri(old.id), "wt")?.use(body) ?: throw IllegalStateException()
                    return
                } catch (e: Exception) {
                    try { DocumentsContract.deleteDocument(c.contentResolver, uri(old.id)) } catch (_: Exception) {}
                }
            }
            val doc = DocumentsContract.createDocument(c.contentResolver, uri(docId), mime, name) ?: throw IllegalStateException("Can't create $name")
            c.contentResolver.openOutputStream(doc)?.use(body) ?: throw IllegalStateException("Can't write $name")
        }
    }

    // ---------------- rows ----------------

    private fun columns(db: MemoDb, t: String): List<String> {
        val out = mutableListOf<String>()
        db.readableDatabase.rawQuery("PRAGMA table_info($t)", null).use { c -> while (c.moveToNext()) out += c.getString(1) }
        return out - "id"
    }

    private fun rows(db: MemoDb, t: String, cols: List<String>): List<Pair<Long, JSONObject>> {
        val out = mutableListOf<Pair<Long, JSONObject>>()
        db.readableDatabase.rawQuery("SELECT id, ${cols.joinToString(",")} FROM $t", null).use { c ->
            while (c.moveToNext()) {
                val o = JSONObject()
                for ((i, col) in cols.withIndex()) {
                    val k = i + 1
                    when (c.getType(k)) {
                        Cursor.FIELD_TYPE_NULL -> o.put(col, JSONObject.NULL)
                        Cursor.FIELD_TYPE_INTEGER -> o.put(col, c.getLong(k))
                        Cursor.FIELD_TYPE_FLOAT -> o.put(col, c.getDouble(k))
                        else -> o.put(col, c.getString(k))
                    }
                }
                out += c.getLong(0) to o
            }
        }
        return out
    }

    /** Same thing made on two phones before they synced (e.g. default categories, a restored backup). */
    private fun natural(t: String, o: JSONObject): String = when (t) {
        "memos" -> o.optLong("created_at").toString() + "|" + o.optString("type")
        "categories", "wallets", "goals" -> o.optString("name").lowercase().trim()
        "debts" -> o.optString("person").lowercase().trim() + "|" + o.optLong("created")
        "presets" -> o.optString("label").lowercase().trim()
        else -> o.optString("uid")
    }

    private fun values(o: JSONObject, cols: List<String>, memoDir: File?): ContentValues {
        val v = ContentValues()
        for (col in cols) {
            if (!o.has(col)) continue
            val x = o.get(col)
            when {
                x == JSONObject.NULL -> v.putNull(col)
                col == "path" && memoDir != null -> v.put(col, File(memoDir, File(x.toString()).name).absolutePath)
                x is Int -> v.put(col, x.toLong())
                x is Long -> v.put(col, x)
                x is Double -> v.put(col, x)
                x is Boolean -> v.put(col, if (x) 1 else 0)
                else -> v.put(col, x.toString())
            }
        }
        return v
    }

    // ---------------- the sync ----------------

    data class Result(val pulled: Int, val pushed: Boolean, val devices: Int)

    @Synchronized
    fun run(c: Context): Result {
        val tree = folder(c) ?: throw IllegalStateException("Choose a sync folder first")
        // Android/Drive can drop the folder permission (app reinstalled, Drive data cleared, folder moved…)
        if (!hasAccess(c, tree)) throw SecurityException(NO_ACCESS)
        val root = Folder(c, tree, DocumentsContract.getTreeDocumentId(tree))
        val db = MemoDb(c)
        val me = deviceId(c)
        val memoDir = MemoDb.memoDir(c)
        var kids = root.list()
        // reuse the same "files" folder (Drive can be slow to list a folder it just made)
        val filesDir = p(c).getString("sync_files_id", null)?.takeIf { id -> p(c).getString("sync_files_tree", "") == tree.toString() && kids.any { it.id == id } }
            ?.let { Folder(c, tree, it) } ?: root.sub("files", kids).also {
                p(c).edit().putString("sync_files_id", it.docId).putString("sync_files_tree", tree.toString()).apply()
            }
        val remoteFiles = filesDir.list().associateBy { it.name }
        val uploaded = File(c.filesDir, "sync_uploaded.txt").let { f -> if (f.exists()) f.readLines().toMutableSet() else mutableSetOf() }

        // 1. read the other phones
        val others = kids.filter { !it.dir && it.name.startsWith("state-") && it.name.endsWith(".json") && it.name != "state-$me.json" }
            .mapNotNull { d -> try { JSONObject(root.read(d.id).bufferedReader().use { it.readText() }) } catch (e: Exception) { CrashLog.report(c, "sync read ${d.name}", e); null } }

        val changedMemos = mutableSetOf<Long>()
        val deletedMemos = mutableListOf<Memo>()
        var pulled = 0
        val w = db.writableDatabase
        val myP = Partner.personId(c)
        // who is who: phones of the same person share everything; a partner shares memos/tasks + Tabung bersama
        // a phone on an old version (before sharing) belongs to the first person, never to the partner
        val personOf = { st: JSONObject -> st.optString("person").ifBlank { Partner.DEFAULT } }
        Partner.learn(c, others.map { personOf(it) to it.optString("person_name") })
        val activity = mutableListOf<JSONObject>()
        val assigned = mutableListOf<Long>()
        fun moneyRow(o: JSONObject) = (o.has("amount") && o.get("amount") != JSONObject.NULL) || o.optString("type") == MemoType.TRANSFER
        fun sharedRow(t: String, o: JSONObject) = when (t) {
            "memos" -> o.optInt("only_me") == 0 && !moneyRow(o)
            "goals" -> o.optInt("shared") == 1
            else -> false
        }
        w.beginTransaction()
        try {
            w.execSQL("UPDATE memos SET owner=? WHERE owner=''", arrayOf<Any>(myP))
            w.execSQL("UPDATE goals SET owner=? WHERE owner=''", arrayOf<Any>(myP))
            for (t in MemoDb.SYNC_TABLES) {
                val cols = columns(db, t)
                val local = rows(db, t, cols)
                val byUid = HashMap<String, Pair<Long, JSONObject>>()
                val byNat = HashMap<String, Pair<Long, JSONObject>>()
                for (r in local) { byUid[r.second.optString("uid")] = r; byNat[natural(t, r.second)] = r }
                val tombs = HashMap<String, Long>()
                w.rawQuery("SELECT uid, at FROM tombstones WHERE tbl=?", arrayOf(t)).use { cur -> while (cur.moveToNext()) tombs[cur.getString(0)] = cur.getLong(1) }

                for (st in others) {
                    val sp = personOf(st)
                    val same = sp == myP
                    if (!same && t != "memos" && t != "goals") continue // partner's money, wallets, settings stay theirs
                    val spName = st.optString("person_name").ifBlank { "Partner" }
                    val arr = st.optJSONObject("tables")?.optJSONArray(t) ?: continue
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val uid = o.optString("uid"); if (uid.isBlank()) continue
                        val upd = o.optLong("updated_at")
                        val mine = byUid[uid]
                        if (!same && !sharedRow(t, o)) {
                            // partner made it private (or it's money): drop our copy of their item, quietly
                            if (mine != null && mine.second.optString("owner") == sp) {
                                if (t == "memos") db.get(mine.first)?.let { deletedMemos += it }
                                w.delete(t, "id=?", arrayOf(mine.first.toString()))
                                w.delete("tombstones", "tbl=? AND uid=?", arrayOf(t, uid))
                                byUid.remove(uid); changedMemos.remove(mine.first)
                            }
                            continue
                        }
                        if (mine != null) {
                            val localUpd = mine.second.optLong("updated_at")
                            if (t == "goals" && o.optInt("shared") == 1 && mine.second.optInt("shared") == 1) {
                                // Tabung bersama: each person's savings are kept separately, so none get lost
                                val lc = mine.second.optString("contrib")
                                val merged = Partner.mergeContrib(lc, o.optString("contrib"))
                                if (!same) activity += Partner.goalChanges(c, lc, merged, sp, spName, o.optString("name"))
                                if (merged != lc || upd > localUpd) {
                                    val v = values(if (upd > localUpd) o else mine.second, cols, null)
                                    v.put("contrib", merged); v.put("saved", Partner.contribTotal(merged))
                                    v.put("updated_at", maxOf(upd, localUpd) + if (merged != lc) 1 else 0)
                                    w.update(t, v, "id=?", arrayOf(mine.first.toString()))
                                    byUid[uid] = mine.first to JSONObject(o.toString()).put("contrib", merged)
                                    pulled++
                                }
                                continue
                            }
                            if (upd > localUpd) {
                                w.update(t, values(o, cols, if (t == "memos") memoDir else null), "id=?", arrayOf(mine.first.toString()))
                                if (t == "memos") {
                                    changedMemos += mine.first
                                    if (o.optString("assignee") == myP && mine.second.optString("assignee") != myP) assigned += mine.first
                                    if (!same) activity += JSONObject().put("sp", sp).put("who", spName).put("t", o.optString("text").take(60))
                                        .put("k", if (o.optLong("done_at") > 0 && mine.second.optLong("done_at") == 0L) "done" else "updated").put("at", System.currentTimeMillis())
                                }
                                byUid[uid] = mine.first to o
                                pulled++
                            }
                            continue
                        }
                        if ((tombs[uid] ?: -1L) >= upd) continue // deleted here after that change
                        val twin = if (same) byNat[natural(t, o)] else null
                        if (twin != null && twin.second.optString("uid") != uid) {
                            // the same thing made on both phones: keep one uid (the smaller), newest values
                            val twinUid = twin.second.optString("uid")
                            if (uid < twinUid) {
                                val v = if (upd > twin.second.optLong("updated_at")) values(o, cols, if (t == "memos") memoDir else null)
                                else ContentValues().apply { put("uid", uid); put("updated_at", twin.second.optLong("updated_at") + 1) }
                                w.update(t, v, "id=?", arrayOf(twin.first.toString()))
                                byUid.remove(twinUid)
                                // phones that already got the old uid drop it and take this one
                                w.execSQL("INSERT OR REPLACE INTO tombstones(tbl, uid, at) VALUES(?, ?, ?)", arrayOf<Any>(t, twinUid, System.currentTimeMillis()))
                                byUid[uid] = twin.first to o
                                if (t == "memos") changedMemos += twin.first
                                pulled++
                            }
                            continue
                        }
                        val id = w.insert(t, null, values(o, cols, if (t == "memos") memoDir else null))
                        if (id > 0) {
                            byUid[uid] = id to o
                            byNat[natural(t, o)] = id to o
                            if (t == "goals" && !same) activity += JSONObject().put("sp", sp).put("who", spName).put("t", o.optString("name")).put("k", "created").put("at", System.currentTimeMillis())
                            if (t == "memos") {
                                changedMemos += id
                                if (o.optString("assignee") == myP && o.optString("owner") != myP) assigned += id
                                if (!same) activity += JSONObject().put("sp", sp).put("who", spName).put("t", o.optString("text").take(60)).put("k", "added").put("at", System.currentTimeMillis())
                            }
                            pulled++
                        }
                    }
                    // deletes made on that phone
                    val ts = st.optJSONArray("tombstones") ?: continue
                    for (i in 0 until ts.length()) {
                        val o = ts.optJSONObject(i) ?: continue
                        if (o.optString("tbl") != t) continue
                        val uid = o.optString("uid")
                        val mine = byUid[uid] ?: continue
                        if (mine.second.optLong("updated_at") > o.optLong("at")) continue // changed here after it was deleted there
                        if (!same && !sharedRow(t, mine.second)) continue // a partner can only delete what's shared
                        if (!same && t == "memos") activity += JSONObject().put("sp", sp).put("who", spName).put("t", mine.second.optString("text").take(60)).put("k", "deleted").put("at", System.currentTimeMillis())
                        if (t == "memos") db.get(mine.first)?.let { deletedMemos += it }
                        w.delete(t, "id=?", arrayOf(mine.first.toString()))
                        byUid.remove(uid)
                        changedMemos.remove(mine.first)
                        pulled++
                    }
                }
            }
            w.execSQL("DELETE FROM tombstones WHERE at<?", arrayOf<Any>(System.currentTimeMillis() - KEEP_TOMBS))
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }

        // partner's money, to look at (read only) — and what's new in it
        for (st in others) {
            val sp = personOf(st)
            if (sp != myP) st.optJSONObject("money")?.let { activity += Partner.saveMoney(c, sp, st.optString("person_name"), it) }
        }
        if (activity.isNotEmpty()) Partner.addActivity(c, activity)
        Partner.notifyChanges(c, activity, others.map { personOf(it) }.filter { it != myP }.distinct())
        for (id in assigned) db.get(id)?.let { Partner.notifyAssigned(c, it) }

        // 2. files: fetch what's missing here
        for (id in changedMemos) {
            val m = db.get(id) ?: continue
            val path = m.path ?: continue
            val f = File(path)
            if (f.exists()) continue
            val doc = remoteFiles[f.name] ?: continue
            try {
                val tmp = File(f.parentFile, f.name + ".part")
                filesDir.read(doc.id).use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                tmp.renameTo(f)
            } catch (e: Exception) { CrashLog.report(c, "sync download ${f.name}", e) }
        }
        for (m in deletedMemos) {
            Reminders.cancel(c, m)
            m.path?.let { File(it).delete() }
        }
        // reminders for what changed
        val now = System.currentTimeMillis()
        for (id in changedMemos) {
            val m = db.get(id) ?: continue
            Reminders.cancel(c, m)
            if (m.deletedAt == 0L && m.doneAt == 0L && m.remindAt > now) Reminders.schedule(c, m)
        }
        if (pulled > 0) { Categories.invalidate(); Tasks.changed(c) }

        // 3. settings: newest phone wins
        val myMtime = p(c).getLong("sync_settings_mtime", 0)
        val newest = others.filter { personOf(it) == myP }.mapNotNull { it.optJSONObject("settings") }.maxByOrNull { it.optLong("mtime") }
        if (newest != null && newest.optLong("mtime") > myMtime) {
            applySettings(c, newest)
            pulled++
        }

        // 4. upload my files that the folder doesn't have yet
        for (m in db.all() + db.trash()) {
            val f = m.path?.let { File(it) } ?: continue
            // upload each file once (Drive may not list a file it just got for a while)
            if (!f.exists() || remoteFiles.containsKey(f.name) || f.name in uploaded) continue
            try {
                filesDir.write(f.name, "application/octet-stream", emptyList()) { out -> f.inputStream().use { it.copyTo(out) } }
                uploaded += f.name
                File(c.filesDir, "sync_uploaded.txt").writeText(uploaded.joinToString("\n"))
            } catch (e: Exception) { CrashLog.report(c, "sync upload ${f.name}", e) }
        }

        // 5. secret vault
        kids = root.list()
        try { syncVault(c, root, kids) } catch (e: Exception) { CrashLog.report(c, "sync vault", e) }

        // 6. write my state
        val state = JSONObject()
            .put("device", me)
            .put("name", Build.MANUFACTURER + " " + Build.MODEL)
            .put("time", System.currentTimeMillis())
            .put("v", 2)
            .put("person", myP)
            .put("person_name", Partner.myName(c))
        val tables = JSONObject()
        for (t in MemoDb.SYNC_TABLES) {
            val cols = columns(db, t)
            val arr = JSONArray()
            for ((_, o) in rows(db, t, cols)) {
                if (t == "memos" && o.has("path") && o.get("path") != JSONObject.NULL) o.put("path", File(o.getString("path")).name)
                arr.put(o)
            }
            tables.put(t, arr)
        }
        state.put("tables", tables)
        val tombArr = JSONArray()
        w.rawQuery("SELECT tbl, uid, at FROM tombstones", null).use { cur ->
            while (cur.moveToNext()) tombArr.put(JSONObject().put("tbl", cur.getString(0)).put("uid", cur.getString(1)).put("at", cur.getLong(2)))
        }
        state.put("tombstones", tombArr)
        state.put("settings", settingsJson(c))
        try { state.put("money", Partner.moneySummary(c)) } catch (e: Exception) { CrashLog.report(c, "sync money", e) }
        // only write when something changed (saves data / Drive churn)
        val hash = (state.optJSONObject("tables").toString() + tombArr.toString() + state.optJSONObject("settings").toString() +
            state.optString("person_name") + state.optJSONObject("money").toString()).hashCode().toString()
        val haveMine = kids.any { it.name == "state-$me.json" }
        if (!haveMine || hash != p(c).getString("sync_state_hash", "")) {
            root.write("state-$me.json", "application/json", kids) { it.write(state.toString().toByteArray()) }
            p(c).edit().putString("sync_state_hash", hash).apply()
        }

        p(c).edit().putString("sync_found", "${others.size} other phone file(s) found · ${pulled} changes pulled · ${MemoDb(c).all().size} memos here").apply()
        val names = (others.map { it.optString("name") } + listOf(Build.MANUFACTURER + " " + Build.MODEL)).filter { it.isNotBlank() }
        p(c).edit().putLong("sync_last", System.currentTimeMillis()).putString("sync_error", "")
            .putString("sync_devices", names.joinToString(", ")).apply()
        return Result(pulled, true, others.size + 1)
    }

    private fun settingsJson(c: Context): JSONObject {
        val vals = JSONObject()
        for ((k, v) in p(c).all) {
            if (!synced(k) || v == null) continue
            val o = JSONObject()
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                is Set<*> -> o.put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            vals.put(k, o)
        }
        return JSONObject().put("mtime", p(c).getLong("sync_settings_mtime", 0)).put("values", vals)
    }

    private fun applySettings(c: Context, s: JSONObject) {
        val vals = s.optJSONObject("values") ?: return
        applying = true
        try {
            val e = p(c).edit()
            for (k in vals.keys()) {
                if (!synced(k)) continue
                val o = vals.optJSONObject(k) ?: continue
                when (o.optString("t")) {
                    "b" -> e.putBoolean(k, o.optBoolean("v"))
                    "i" -> e.putInt(k, o.optInt("v"))
                    "l" -> e.putLong(k, o.optLong("v"))
                    "f" -> e.putFloat(k, o.optDouble("v").toFloat())
                    "s" -> e.putString(k, o.optString("v"))
                    "set" -> o.optJSONArray("v")?.let { a -> e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet()) }
                }
            }
            e.putLong("sync_settings_mtime", s.optLong("mtime"))
            e.commit()
        } finally {
            applying = false
        }
        Categories.invalidate()
        try { Summaries.schedule(c) } catch (_: Exception) {}
    }

    private fun syncVault(c: Context, root: Folder, kids: List<Folder.Doc>) {
        val vName = "vault-" + Partner.personId(c)
        val metaDoc = kids.firstOrNull { it.name == "$vName.json" }
        val meta = metaDoc?.let { d -> try { JSONObject(root.read(d.id).bufferedReader().use { it.readText() }) } catch (e: Exception) { null } }
        val remoteAt = meta?.optLong("mtime") ?: 0L
        val localAt = Vault.changedAt(c)
        val seen = p(c).getLong("sync_vault_seen", 0)
        val applied = p(c).getLong("sync_vault_applied", 0)
        val localChanged = localAt > 0 && localAt > seen
        val zipDoc = kids.firstOrNull { it.name == "$vName.zip" }

        if (remoteAt > applied && meta?.optString("device") != deviceId(c) && zipDoc != null && !(localChanged && localAt > remoteAt)) {
            if (Vault.isOpen()) return // try again when it's closed
            Vault.restoreDir(c).deleteRecursively()
            root.read(zipDoc.id).use { inp ->
                ZipInputStream(inp).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        if (!e.isDirectory && (e.name.startsWith("vault/") || e.name.startsWith("vault_decoy/"))) Vault.restoreEntry(c, e.name, z)
                        z.closeEntry(); e = z.nextEntry
                    }
                }
            }
            Vault.finishRestore(c, force = true)
            p(c).edit().putLong("sync_vault_applied", remoteAt).putLong("sync_vault_seen", Vault.changedAt(c)).apply()
            return
        }
        if (localChanged && localAt > remoteAt) {
            val tmp = File(c.cacheDir, "vault-sync.zip")
            ZipOutputStream(tmp.outputStream()).use { z -> Vault.writeBackup(c, z, withVideo = true) }
            root.write("$vName.zip", "application/zip", kids) { out -> tmp.inputStream().use { it.copyTo(out) } }
            tmp.delete()
            val m = JSONObject().put("mtime", localAt).put("device", deviceId(c))
            root.write("$vName.json", "application/json", kids) { it.write(m.toString().toByteArray()) }
            p(c).edit().putLong("sync_vault_seen", localAt).putLong("sync_vault_applied", localAt).apply()
        }
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try {
        Sync.run(applicationContext)
        Result.success()
    } catch (e: Exception) {
        CrashLog.report(applicationContext, "sync", e)
        val noAccess = e is SecurityException
        applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("sync_error", if (noAccess) Sync.NO_ACCESS else e.message ?: e.javaClass.simpleName).apply()
        // retrying won't help until the folder is picked again
        if (noAccess) Result.failure() else Result.retry()
    }
}
