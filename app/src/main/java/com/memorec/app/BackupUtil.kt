package com.memorec.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup = one zip with memos.json + all media files. Save it to Google Drive, restore it anywhere. */
object BackupUtil {

    fun export(ctx: Context): File {
        val dir = File(ctx.cacheDir, "backup").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "MemoRec-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip"
        val out = File(dir, name)
        val memos = MemoDb(ctx).all()

        ZipOutputStream(FileOutputStream(out)).use { zip ->
            val arr = JSONArray()
            for (m in memos) {
                arr.put(JSONObject().apply {
                    put("type", m.type)
                    put("text", m.text)
                    put("file", m.path?.let { File(it).name } ?: JSONObject.NULL)
                    put("createdAt", m.createdAt)
                    put("durationMs", m.durationMs)
                    put("tag", m.tag)
                    put("lat", m.lat ?: JSONObject.NULL)
                    put("lng", m.lng ?: JSONObject.NULL)
                    put("amount", m.amount ?: JSONObject.NULL)
                    put("remindAt", m.remindAt)
                    put("pinned", m.pinned)
                    put("extra", m.extra)
                    put("flow", m.flow)
                    put("distanceKm", m.distanceKm)
                    put("dueAt", m.dueAt)
                    put("wallet", m.wallet)
                    put("repeat", m.repeat)
                    put("geo", m.geo)
                    put("task", m.task)
                    put("doneAt", m.doneAt)
                    put("priority", m.priority)
                    put("sort", m.sort)
                    put("project", m.project)
                })
            }
            val cats = JSONArray()
            for (c in MemoDb(ctx).categories()) {
                cats.put(JSONObject().apply {
                    put("name", c.name); put("emoji", c.emoji); put("color", c.color)
                    put("kind", c.kind); put("budget", c.budget); put("sort", c.sort)
                })
            }
            zip.putNextEntry(ZipEntry("categories.json"))
            zip.write(cats.toString(2).toByteArray())
            zip.closeEntry()

            val db = MemoDb(ctx)
            val money = JSONObject()
            money.put("wallets", JSONArray().apply { db.wallets().forEach { put(JSONObject().put("name", it.name).put("emoji", it.emoji).put("opening", it.opening).put("sort", it.sort)) } })
            money.put("goals", JSONArray().apply { db.goals().forEach { put(JSONObject().put("name", it.name).put("emoji", it.emoji).put("target", it.target).put("saved", it.saved).put("deadline", it.deadline).put("created", it.created)) } })
            money.put("debts", JSONArray().apply { db.debts(true).forEach { put(JSONObject().put("person", it.person).put("amount", it.amount).put("dir", it.dir).put("note", it.note).put("dueAt", it.dueAt).put("settled", it.settled).put("created", it.created).put("phone", it.phone)) } })
            money.put("presets", JSONArray().apply { db.presets().forEach { put(JSONObject().put("label", it.label).put("amount", it.amount).put("tag", it.tag).put("wallet", it.wallet).put("sort", it.sort)) } })
            zip.putNextEntry(ZipEntry("money.json"))
            zip.write(money.toString(2).toByteArray())
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("memos.json"))
            zip.write(arr.toString(2).toByteArray())
            zip.closeEntry()

            for (m in memos) {
                val f = m.path?.let { File(it) } ?: continue
                if (!f.exists()) continue
                zip.putNextEntry(ZipEntry("files/" + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            // secret vault: stays encrypted inside the backup
            Vault.writeBackup(ctx, zip)
        }
        return out
    }

    /** Returns how many memos were added (existing ones are skipped). */
    fun restore(ctx: Context, uri: Uri): Int {
        val memoDir = MemoDb.memoDir(ctx)
        var json: String? = null
        var catsJson: String? = null
        var moneyJson: String? = null
        Vault.restoreDir(ctx).deleteRecursively()
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        if (e.name == "memos.json") {
                            val buf = ByteArrayOutputStream()
                            zip.copyTo(buf)
                            json = buf.toString("UTF-8")
                        } else if (e.name == "money.json") {
                            val buf = ByteArrayOutputStream()
                            zip.copyTo(buf)
                            moneyJson = buf.toString("UTF-8")
                        } else if (e.name == "categories.json") {
                            val buf = ByteArrayOutputStream()
                            zip.copyTo(buf)
                            catsJson = buf.toString("UTF-8")
                        } else if (e.name.startsWith("vault/") || e.name.startsWith("vault_decoy/")) {
                            Vault.restoreEntry(ctx, e.name, zip)
                        } else if (e.name.startsWith("files/")) {
                            // keep only the file name (blocks "../" paths)
                            val safe = File(e.name).name
                            if (safe.isNotBlank()) FileOutputStream(File(memoDir, safe)).use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                    e = zip.nextEntry
                }
            }
        }
        val text = json ?: run {
            Vault.restoreDir(ctx).deleteRecursively()
            throw IllegalArgumentException("Not a Memo Rec backup")
        }
        Vault.finishRestore(ctx)
        val db = MemoDb(ctx)
        catsJson?.let { cj ->
            val have = db.categories()
            val ca = JSONArray(cj)
            for (i in 0 until ca.length()) {
                val o = ca.getJSONObject(i)
                val name = o.getString("name")
                if (have.any { it.name.equals(name, true) }) continue
                db.insertCategory(
                    Category(
                        name = name, emoji = o.optString("emoji"), color = o.optInt("color", Categories.PALETTE[0]),
                        kind = o.optInt("kind"), budget = o.optDouble("budget", 0.0), sort = o.optInt("sort", 99)
                    )
                )
            }
            Categories.invalidate()
        }
        moneyJson?.let { mj ->
            try {
                val o = JSONObject(mj)
                val haveW = db.wallets().map { it.name }
                o.optJSONArray("wallets")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { w ->
                    if (w.getString("name") !in haveW) db.saveWallet(Wallet(name = w.getString("name"), emoji = w.optString("emoji"), opening = w.optDouble("opening", 0.0), sort = w.optInt("sort")))
                } }
                val haveG = db.goals().map { it.name }
                o.optJSONArray("goals")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { g ->
                    if (g.getString("name") !in haveG) db.saveGoal(Goal(name = g.getString("name"), emoji = g.optString("emoji"), target = g.optDouble("target", 0.0),
                        saved = g.optDouble("saved", 0.0), deadline = g.optLong("deadline"), created = g.optLong("created", System.currentTimeMillis())))
                } }
                val haveD = db.debts(true).map { it.person + it.created }
                o.optJSONArray("debts")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { d ->
                    if (d.getString("person") + d.optLong("created") !in haveD) {
                        val id = db.saveDebt(Debt(person = d.getString("person"), amount = d.optDouble("amount", 0.0), dir = d.optInt("dir", 1), note = d.optString("note"),
                            dueAt = d.optLong("dueAt"), settled = d.optBoolean("settled"), created = d.optLong("created"), phone = d.optString("phone")))
                        DebtReminders.schedule(ctx, db.debt(id) ?: return@let)
                    }
                } }
                val haveP = db.presets().map { it.label }
                o.optJSONArray("presets")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { p ->
                    if (p.getString("label") !in haveP) db.savePreset(Preset(label = p.getString("label"), amount = p.optDouble("amount", 0.0), tag = p.optString("tag"), wallet = p.optString("wallet"), sort = p.optInt("sort")))
                } }
            } catch (e: Exception) {
            }
        }
        val arr = JSONArray(text)
        var added = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val type = o.getString("type")
            val createdAt = o.getLong("createdAt")
            if (db.exists(createdAt, type)) continue
            val file = if (o.isNull("file")) null else File(memoDir, File(o.getString("file")).name).absolutePath
            val m = db.insert(
                Memo(
                    type = type,
                    text = o.optString("text"),
                    path = file,
                    createdAt = createdAt,
                    durationMs = o.optLong("durationMs"),
                    tag = o.optString("tag"),
                    lat = if (o.isNull("lat")) null else o.getDouble("lat"),
                    lng = if (o.isNull("lng")) null else o.getDouble("lng"),
                    amount = if (o.isNull("amount")) null else o.getDouble("amount"),
                    remindAt = o.optLong("remindAt"),
                    pinned = o.optBoolean("pinned"),
                    extra = o.optString("extra"),
                    flow = if (o.has("flow")) o.optInt("flow") else if (o.isNull("amount")) 0 else -1,
                    distanceKm = o.optDouble("distanceKm", 0.0),
                    dueAt = o.optLong("dueAt", o.optLong("remindAt")),
                    wallet = o.optString("wallet"),
                    repeat = o.optString("repeat"),
                    geo = o.optString("geo"),
                    task = o.optBoolean("task"),
                    doneAt = o.optLong("doneAt"),
                    priority = o.optInt("priority"),
                    sort = o.optLong("sort"),
                    project = o.optString("project")
                )
            )
            Reminders.schedule(ctx, m)
            if (m.geo.isNotBlank()) GeoReminders.register(ctx, m)
            added++
        }
        return added
    }
}
