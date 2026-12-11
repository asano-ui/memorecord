package com.memorec.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One thing in the vault. kind = password | photo | doc | seed */
class VaultItem(val o: JSONObject) {
    val id: String get() = o.getString("id")
    val kind: String get() = o.getString("kind")
    var title: String
        get() = o.optString("title")
        set(v) { o.put("title", v) }
    val isVideo get() = o.optBoolean("video")
    val mime: String get() = o.optString("mime", "application/octet-stream")
    val size get() = o.optLong("size")
    val fileName: String get() = o.optString("name", "file")
    fun str(k: String): String = o.optString(k)
    fun put(k: String, v: Any) { o.put(k, v) }
}

class VaultException(msg: String) : Exception(msg)

/**
 * Files (all in the app's private folder):
 *   vault/header.json   – salts + wrapped master key (never the key itself)
 *   vault/index.bin     – encrypted list of items
 *   vault/blobs/ID.bin  – encrypted file (photo / document)
 *   vault/blobs/ID.vid  – encrypted video
 *   vault/blobs/ID.th   – encrypted small preview
 */
object Vault {
    const val MAX_FILE = 2L * 1024 * 1024 * 1024 // 2 GB
    const val MAX_TRIES = 10

    enum class Unlock { OK, WRONG, USE_RECOVERY }

    private var key: ByteArray? = null
    private var items: MutableList<VaultItem>? = null
    private val thumbs = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    /** Recovery code shown during setup (kept across screen rotation). */
    var pendingCode: String? = null
    /** Set when leaving for a file picker etc., so the vault doesn't lock. */
    @Volatile var staying = false
    var visible = 0
    var lastRestoreNote: String? = null

    val unlocked get() = key != null

    /** True while the decoy vault (opened with the decoy password) is open. */
    @Volatile var decoy = false
        private set

    fun dir(c: Context) = File(c.filesDir, if (decoy) "vault_decoy" else "vault")
    private fun mainDir(c: Context) = File(c.filesDir, "vault")
    private fun decoyDir(c: Context) = File(c.filesDir, "vault_decoy")
    fun hasDecoy(c: Context) = File(decoyDir(c), "header.json").exists()
    private fun blobs(c: Context) = File(dir(c), "blobs").apply { mkdirs() }
    private fun headerFile(c: Context) = File(dir(c), "header.json")
    private fun indexFile(c: Context) = File(dir(c), "index.bin")
    fun tempDir(c: Context) = File(c.cacheDir, "vtmp")

    fun exists(c: Context) = File(mainDir(c), "header.json").exists()
    private fun mainHeader(c: Context) = JSONObject(File(mainDir(c), "header.json").readText())
    private fun writeMainHeader(c: Context, h: JSONObject) = atomicWrite(File(mainDir(c), "header.json"), h.toString().toByteArray())

    private fun prefs(c: Context) = c.getSharedPreferences("vault", Context.MODE_PRIVATE)

    private fun header(c: Context) = JSONObject(headerFile(c).readText())

    private fun writeHeader(c: Context, h: JSONObject) = atomicWrite(headerFile(c), h.toString().toByteArray())

    private fun atomicWrite(f: File, data: ByteArray) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(f)) {
            f.delete()
            if (!tmp.renameTo(f)) throw IOException("Could not save")
        }
    }

    // ---------------- setup & unlock ----------------

    /** Creates a new, empty vault and unlocks it. Runs the slow key steps — call off the main thread. */
    fun create(c: Context, password: CharArray, code: String, agreedAt: Long) {
        decoy = false
        val master = VaultCrypto.random(32)
        val h = JSONObject()
        h.put("v", 1)
        h.put("created", System.currentTimeMillis())
        h.put("agreedAt", agreedAt)
        setPasswordInto(h, master, password)
        setCodeInto(h, master, code)
        h.put("bio", "")
        dir(c).mkdirs()
        blobs(c)
        writeHeader(c, h)
        key = master
        items = mutableListOf()
        saveIndex(c)
        resetFails(c)
    }

    private fun setPasswordInto(h: JSONObject, master: ByteArray, password: CharArray) {
        val salt = VaultCrypto.random(16)
        val kek = VaultCrypto.derive(password, salt, VaultCrypto.PW_ROUNDS)
        val wrapped = VaultCrypto.seal(kek, master, "pw")
        kek.fill(0)
        h.put("pwSalt", VaultCrypto.b64(salt))
        h.put("pwRounds", VaultCrypto.PW_ROUNDS)
        // second lock with the phone's security chip
        h.put("pw", VaultCrypto.b64(VaultCrypto.deviceSeal(wrapped)))
        h.put("pwDevice", true)
    }

    private fun setCodeInto(h: JSONObject, master: ByteArray, code: String) {
        val salt = VaultCrypto.random(16)
        val kek = VaultCrypto.derive(VaultCrypto.normalizeCode(code).toCharArray(), salt, VaultCrypto.RC_ROUNDS)
        h.put("rcSalt", VaultCrypto.b64(salt))
        h.put("rcRounds", VaultCrypto.RC_ROUNDS)
        h.put("rc", VaultCrypto.b64(VaultCrypto.seal(kek, master, "rc")))
        kek.fill(0)
    }

    private fun passwordWrap(h: JSONObject): ByteArray? {
        val s = h.optString("pw")
        if (s.isEmpty()) return null
        val raw = VaultCrypto.unb64(s)
        return if (h.optBoolean("pwDevice")) VaultCrypto.deviceOpen(raw) else raw
    }

    private fun masterFromPassword(h: JSONObject, password: CharArray): ByteArray? {
        val wrapped = try {
            passwordWrap(h) ?: return null
        } catch (e: Exception) {
            throw VaultException("keystore")
        }
        val kek = VaultCrypto.derive(password, VaultCrypto.unb64(h.getString("pwSalt")), h.optInt("pwRounds", VaultCrypto.PW_ROUNDS))
        return try {
            VaultCrypto.open(kek, wrapped, "pw")
        } catch (e: Exception) {
            null
        } finally {
            kek.fill(0)
        }
    }

    /** Slow (password stretching) — call off the main thread. */
    fun unlockPassword(c: Context, password: CharArray): Unlock {
        decoy = false
        val r = unlockSpace(c, password)
        if (r != Unlock.WRONG || !hasDecoy(c)) return r
        // not the real password: maybe the decoy one
        decoy = true
        val d = try { unlockSpace(c, password) } catch (e: Exception) { Unlock.WRONG }
        if (d == Unlock.OK) return Unlock.OK
        decoy = false
        return Unlock.WRONG
    }

    private fun unlockSpace(c: Context, password: CharArray): Unlock {
        val h = header(c)
        if (h.optString("pw").isEmpty()) return Unlock.USE_RECOVERY
        val m = try {
            masterFromPassword(h, password)
        } catch (e: VaultException) {
            return Unlock.USE_RECOVERY
        }
        if (m == null) return Unlock.WRONG
        open(c, m)
        return Unlock.OK
    }

    fun checkPassword(c: Context, password: CharArray): Boolean = try {
        masterFromPassword(header(c), password)?.also { it.fill(0) } != null
    } catch (e: Exception) {
        false
    }

    fun unlockCode(c: Context, code: String): Boolean {
        decoy = false
        val h = header(c)
        val kek = VaultCrypto.derive(
            VaultCrypto.normalizeCode(code).toCharArray(), VaultCrypto.unb64(h.getString("rcSalt")),
            h.optInt("rcRounds", VaultCrypto.RC_ROUNDS)
        )
        val m = try {
            VaultCrypto.open(kek, VaultCrypto.unb64(h.getString("rc")), "rc")
        } catch (e: Exception) {
            null
        } finally {
            kek.fill(0)
        }
        if (m == null) return false
        open(c, m)
        return true
    }

    private fun open(c: Context, master: ByteArray) {
        key = master
        try {
            loadIndex(c)
        } catch (e: Exception) {
            key = null
            master.fill(0)
            throw e
        }
    }

    /** Needs the vault unlocked. Slow — off the main thread. */
    fun changePassword(c: Context, newPassword: CharArray) {
        val m = key ?: throw VaultException("Locked")
        val h = header(c)
        setPasswordInto(h, m, newPassword)
        writeHeader(c, h)
    }

    fun changeCode(c: Context, code: String) {
        val m = key ?: throw VaultException("Locked")
        val h = header(c)
        setCodeInto(h, m, code)
        writeHeader(c, h)
    }

    fun lock(c: Context) {
        key?.fill(0)
        key = null
        items = null
        thumbs.clear()
        decoy = false
        clearTemp(c)
    }

    /** Second, harmless vault that opens with a different password. */
    fun createDecoy(c: Context, password: CharArray) {
        val wasKey = key
        val wasItems = items
        val wasDecoy = decoy
        try {
            decoy = true
            decoyDir(c).deleteRecursively()
            val master = VaultCrypto.random(32)
            val h = JSONObject().put("v", 1).put("created", System.currentTimeMillis()).put("bio", "")
            setPasswordInto(h, master, password)
            setCodeInto(h, master, VaultCrypto.newRecoveryCode())
            File(decoyDir(c), "blobs").mkdirs()
            writeHeader(c, h)
            key = master
            items = mutableListOf()
            saveIndex(c)
            master.fill(0)
        } finally {
            key = wasKey
            items = wasItems
            decoy = wasDecoy
        }
    }

    fun removeDecoy(c: Context) {
        decoyDir(c).deleteRecursively()
    }

    fun clearTemp(c: Context) {
        tempDir(c).listFiles()?.forEach { it.delete() }
    }

    /** Erases everything in the vault from this phone. */
    fun wipe(c: Context) {
        lock(c)
        mainDir(c).deleteRecursively()
        decoyDir(c).deleteRecursively()
        File(c.filesDir, "intruders").deleteRecursively()
        VaultCrypto.deleteFingerKey()
        prefs(c).edit().clear().apply()
    }

    // ---------------- fingerprint ----------------

    /** "" = off, "strong" = tied to the security chip, "weak" = phone check only */
    // fingerprint is one gate for the whole vault, kept in the real vault's header
    fun fingerMode(c: Context): String = if (exists(c)) mainHeader(c).optString("bio") else ""

    fun fingerIv(c: Context): ByteArray? = mainHeader(c).optString("bioIv").takeIf { it.isNotEmpty() }?.let { VaultCrypto.unb64(it) }
    fun fingerToken(c: Context): ByteArray? = mainHeader(c).optString("bioCt").takeIf { it.isNotEmpty() }?.let { VaultCrypto.unb64(it) }

    fun setFinger(c: Context, mode: String, iv: ByteArray? = null, token: ByteArray? = null) {
        val h = mainHeader(c)
        h.put("bio", mode)
        h.put("bioIv", iv?.let { VaultCrypto.b64(it) } ?: "")
        h.put("bioCt", token?.let { VaultCrypto.b64(it) } ?: "")
        writeMainHeader(c, h)
        if (mode != "strong") VaultCrypto.deleteFingerKey()
    }

    // ---------------- wrong tries ----------------

    fun wipeOnFail(c: Context) = prefs(c).getBoolean("wipe", false)
    fun setWipeOnFail(c: Context, on: Boolean) = prefs(c).edit().putBoolean("wipe", on).apply()
    fun fails(c: Context) = prefs(c).getInt("fails", 0)

    /** Returns the new count. After 5 wrong tries there is a growing wait. */
    fun addFail(c: Context): Int {
        val n = fails(c) + 1
        val wait = if (n >= 5) 30_000L * (n - 4) else 0L
        prefs(c).edit().putInt("fails", n).putLong("waitUntil", System.currentTimeMillis() + wait).apply()
        return n
    }

    fun waitSeconds(c: Context): Long =
        ((prefs(c).getLong("waitUntil", 0) - System.currentTimeMillis()) / 1000).coerceAtLeast(0)

    fun resetFails(c: Context) = prefs(c).edit().putInt("fails", 0).putLong("waitUntil", 0).apply()

    /** Vault button hidden from Settings (open by long-pressing the Settings title). */
    fun hidden(c: Context) = prefs(c).getBoolean("hidden", false)
    fun setHidden(c: Context, on: Boolean) = prefs(c).edit().putBoolean("hidden", on).apply()

    /** Take a front-camera photo after 3 wrong tries. */
    fun breakIn(c: Context) = prefs(c).getBoolean("breakin", false)
    fun setBreakIn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("breakin", on).apply()

    fun videoInBackup(c: Context) = prefs(c).getBoolean("video_backup", false)
    fun setVideoInBackup(c: Context, on: Boolean) = prefs(c).edit().putBoolean("video_backup", on).apply()

    // ---------------- items ----------------

    private fun k(): ByteArray = key ?: throw VaultException("Vault is locked")

    private fun loadIndex(c: Context) {
        val f = indexFile(c)
        val list = mutableListOf<VaultItem>()
        if (f.exists()) {
            val arr = JSONArray(String(VaultCrypto.open(k(), f.readBytes(), "index")))
            for (i in 0 until arr.length()) list += VaultItem(arr.getJSONObject(i))
        }
        items = list
    }

    private fun saveIndex(c: Context) {
        val arr = JSONArray()
        for (it in items ?: return) arr.put(it.o)
        atomicWrite(indexFile(c), VaultCrypto.seal(k(), arr.toString().toByteArray(), "index"))
    }

    fun list(kind: String): List<VaultItem> =
        (items ?: emptyList()).filter { it.kind == kind }.sortedWith(
            if (kind == "photo") compareByDescending { it.o.optLong("created") }
            else compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        )

    fun count(kind: String) = (items ?: emptyList()).count { it.kind == kind }

    fun all(): List<VaultItem> = items ?: emptyList()

    fun folders(): List<String> = all().map { it.str("folder").trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }

    fun setFolder(c: Context, item: VaultItem, folder: String) {
        item.put("folder", folder.trim())
        saveIndex(c)
    }

    fun get(id: String): VaultItem? = items?.firstOrNull { it.id == id }

    private fun newId() = UUID.randomUUID().toString().replace("-", "")

    /** Password or seed phrase (text only). */
    fun saveText(c: Context, item: VaultItem?, kind: String, fields: Map<String, String>): VaultItem {
        val list = items ?: throw VaultException("Vault is locked")
        val it = item ?: VaultItem(JSONObject().put("id", newId()).put("kind", kind).put("created", System.currentTimeMillis()))
        for ((key, v) in fields) it.put(key, v)
        it.put("updated", System.currentTimeMillis())
        if (item == null) list += it
        saveIndex(c)
        return it
    }

    fun rename(c: Context, item: VaultItem, title: String) {
        item.title = title
        item.put("updated", System.currentTimeMillis())
        saveIndex(c)
    }

    fun delete(c: Context, item: VaultItem) {
        items?.removeAll { it.id == item.id }
        saveIndex(c)
        for (ext in listOf(".bin", ".vid", ".th")) File(blobs(c), item.id + ext).delete()
        thumbs.remove(item.id)
    }

    private fun blobFile(c: Context, item: VaultItem) = File(blobs(c), item.id + if (item.isVideo) ".vid" else ".bin")

    fun hasFile(c: Context, item: VaultItem) = blobFile(c, item).exists()

    /** Encrypts a picked file into the vault. Off the main thread. */
    fun importFile(c: Context, uri: Uri, kind: String, onProgress: (done: Long, total: Long) -> Unit): VaultItem {
        val list = items ?: throw VaultException("Vault is locked")
        val cr = c.contentResolver
        var name = "file"
        var size = -1L
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) {
                cur.getString(0)?.let { name = it }
                if (!cur.isNull(1)) size = cur.getLong(1)
            }
        }
        if (size > MAX_FILE) throw VaultException("$name is bigger than 2 GB")
        if (size > 0 && size + 50_000_000 > c.filesDir.usableSpace) throw VaultException("Not enough space on the phone for $name")
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = cr.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val video = mime.startsWith("video/")
        val id = newId()
        val out = File(blobs(c), id + if (video) ".vid" else ".bin")
        var written = 0L
        try {
            val input = cr.openInputStream(uri) ?: throw VaultException("Can't open $name")
            input.use { inp ->
                BufferedOutputStream(FileOutputStream(out), 256 * 1024).use { o ->
                    VaultCrypto.encryptStream(k(), inp, o) { done ->
                        if (done > MAX_FILE) throw VaultException("$name is bigger than 2 GB")
                        written = done
                        onProgress(done, size)
                    }
                }
            }
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        val o = JSONObject()
            .put("id", id).put("kind", kind).put("title", name).put("name", name)
            .put("mime", mime).put("size", written).put("video", video)
            .put("created", System.currentTimeMillis()).put("updated", System.currentTimeMillis())
        // small preview for the grid
        try {
            val thumb = when {
                mime.startsWith("image/") -> imageThumb(c, uri)
                video -> MediaMetadataRetriever().run {
                    try {
                        setDataSource(c, uri)
                        extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { o.put("durMs", it) }
                        getFrameAtTime(1_000_000)?.let { scale(it, 320) }
                    } finally {
                        release()
                    }
                }
                else -> null
            }
            if (thumb != null) {
                val bos = ByteArrayOutputStream()
                thumb.compress(Bitmap.CompressFormat.JPEG, 80, bos)
                File(blobs(c), "$id.th").writeBytes(VaultCrypto.seal(k(), bos.toByteArray(), "thumb"))
                thumbs[id] = thumb
            }
        } catch (_: Exception) {
        }
        val item = VaultItem(o)
        list += item
        saveIndex(c)
        return item
    }

    private fun imageThumb(c: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
        val bmp = c.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val deg = try {
            c.contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (_: Exception) {
            0
        }
        return rotate(scale(bmp, 320), deg)
    }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return b
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun scale(b: Bitmap, max: Int): Bitmap {
        val big = maxOf(b.width, b.height)
        if (big <= max) return b
        val f = max.toFloat() / big
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    /** Cached preview, or null. Off the main thread for the first load. */
    fun thumb(c: Context, item: VaultItem): Bitmap? {
        thumbs[item.id]?.let { return it }
        val f = File(blobs(c), item.id + ".th")
        if (!f.exists() || key == null) return null
        return try {
            val bytes = VaultCrypto.open(k(), f.readBytes(), "thumb")
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { thumbs[item.id] = it }
        } catch (_: Exception) {
            null
        }
    }

    fun cachedThumb(id: String): Bitmap? = thumbs[id]

    /** Whole file in memory — only for photos and small text files. */
    fun readBytes(c: Context, item: VaultItem): ByteArray {
        val bos = ByteArrayOutputStream(item.size.coerceIn(0, 64L * 1024 * 1024).toInt())
        blobFile(c, item).inputStream().use { VaultCrypto.decryptStream(k(), it, bos) }
        return bos.toByteArray()
    }

    /** Plain copy in the app's private cache (for video / PDF viewing). Deleted when the vault locks. */
    fun tempCopy(c: Context, item: VaultItem, onProgress: (Long) -> Unit = {}): File {
        val dir = tempDir(c).apply { mkdirs() }
        val ext = item.fileName.substringAfterLast('.', "bin").take(5)
        val f = File(dir, item.id + "." + ext)
        if (f.exists() && f.length() == item.size) return f
        try {
            blobFile(c, item).inputStream().use { inp ->
                BufferedOutputStream(FileOutputStream(f), 256 * 1024).use { VaultCrypto.decryptStream(k(), inp, it, onProgress) }
            }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f
    }

    /** Writes a plain (unencrypted) copy to a place the user picked. */
    fun export(c: Context, item: VaultItem, target: Uri, onProgress: (Long) -> Unit) {
        val out = c.contentResolver.openOutputStream(target) ?: throw VaultException("Can't write there")
        out.use { o ->
            blobFile(c, item).inputStream().use { VaultCrypto.decryptStream(k(), it, BufferedOutputStream(o, 256 * 1024), onProgress) }
        }
    }

    // ---------------- backup ----------------

    /**
     * Adds the encrypted vault to the backup zip. The phone-chip layer is removed
     * so it can be restored on a new phone; the password / recovery code is still needed.
     */
    fun writeBackup(c: Context, zip: ZipOutputStream, withVideo: Boolean = videoInBackup(c)) {
        if (!exists(c)) return
        writeSpace(c, zip, mainDir(c), "vault/", withVideo)
        if (hasDecoy(c)) writeSpace(c, zip, decoyDir(c), "vault_decoy/", withVideo)
    }

    /** Is the vault open right now (then sync won't replace it). */
    fun isOpen() = key != null

    /** Newest change time of the vault files (0 = no vault). */
    fun changedAt(c: Context): Long {
        if (!exists(c)) return 0
        return listOf(mainDir(c), decoyDir(c)).flatMap { d -> d.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.map { it.lastModified() }.toList() }.maxOrNull() ?: 0
    }

    private fun writeSpace(c: Context, zip: ZipOutputStream, dir: File, prefix: String, withVideo: Boolean) {
        val h = JSONObject(File(dir, "header.json").readText())
        try {
            passwordWrap(h)?.let { h.put("pw", VaultCrypto.b64(it)) }
        } catch (e: Exception) {
            h.put("pw", "") // chip copy unreadable: recovery code still works
        }
        h.put("pwDevice", false)
        h.put("bio", "")
        h.remove("bioIv")
        h.remove("bioCt")
        zip.putNextEntry(ZipEntry(prefix + "header.json"))
        zip.write(h.toString().toByteArray())
        zip.closeEntry()
        val idx = File(dir, "index.bin")
        if (idx.exists()) {
            zip.putNextEntry(ZipEntry(prefix + "index.bin"))
            idx.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        for (f in File(dir, "blobs").listFiles() ?: emptyArray()) {
            if (f.name.endsWith(".tmp")) continue
            if (f.name.endsWith(".vid") && !withVideo) continue
            zip.putNextEntry(ZipEntry(prefix + "blobs/" + f.name))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private val SAFE_BLOB = Regex("^[0-9a-f]{32}\\.(bin|vid|th)$")

    fun restoreDir(c: Context) = File(c.filesDir, "vault_restore")

    /** Called for each "vault/..." entry of a backup zip. */
    fun restoreEntry(c: Context, name: String, input: java.io.InputStream) {
        val isDecoy = name.startsWith("vault_decoy/")
        val base = if (isDecoy) File(restoreDir(c), "decoy") else restoreDir(c)
        val rel = name.substringAfter('/')
        val target = when {
            rel == "header.json" -> File(base, "header.json")
            rel == "index.bin" -> File(base, "index.bin")
            rel.startsWith("blobs/") && SAFE_BLOB.matches(rel.removePrefix("blobs/")) -> File(File(base, "blobs"), rel.removePrefix("blobs/"))
            else -> return
        }
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { input.copyTo(it) }
    }

    /** After all entries: put the restored vault in place if this phone has none. */
    fun finishRestore(c: Context, force: Boolean = false) {
        val staged = restoreDir(c)
        lastRestoreNote = null
        if (!File(staged, "header.json").exists()) {
            staged.deleteRecursively()
            return
        }
        if (exists(c) && !force) {
            lastRestoreNote = "Secret vault skipped: this phone already has one."
            staged.deleteRecursively()
            return
        }
        lock(c)
        mainDir(c).deleteRecursively()
        decoyDir(c).deleteRecursively()
        val stagedDecoy = File(staged, "decoy")
        if (stagedDecoy.exists()) {
            stagedDecoy.copyRecursively(decoyDir(c), overwrite = true)
            stagedDecoy.deleteRecursively()
        }
        staged.copyRecursively(mainDir(c), overwrite = true)
        staged.deleteRecursively()
        // add this phone's chip layer again
        for (d in listOf(mainDir(c), decoyDir(c))) {
            val hf = File(d, "header.json")
            if (!hf.exists()) continue
            val h = JSONObject(hf.readText())
            val pw = h.optString("pw")
            if (pw.isNotEmpty() && !h.optBoolean("pwDevice")) {
                try {
                    h.put("pw", VaultCrypto.b64(VaultCrypto.deviceSeal(VaultCrypto.unb64(pw))))
                    h.put("pwDevice", true)
                } catch (_: Exception) {
                }
            }
            atomicWrite(hf, h.toString().toByteArray())
        }
        resetFails(c)
        lastRestoreNote = "Secret vault restored. Open it with your password (or recovery code), then turn fingerprint on again."
    }
}
