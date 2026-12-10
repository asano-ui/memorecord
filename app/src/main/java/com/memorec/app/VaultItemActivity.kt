package com.memorec.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.exifinterface.media.ExifInterface
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.DateFormat
import java.util.Date

/** View / edit one vault item. Screenshots blocked, locks when you leave. */
class VaultItemActivity : VaultBaseActivity() {

    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private var item: VaultItem? = null
    private var kind = ""
    private var temp: File? = null
    private var video: VideoView? = null
    private var hideSeed: (() -> Unit)? = null

    private val exporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val it = item ?: return@registerForActivityResult
        if (uri == null || !Vault.unlocked) return@registerForActivityResult
        val (d, bar, label) = progressBox("Exporting…")
        Thread {
            var err: Exception? = null
            try {
                Vault.export(this, it, uri) { done ->
                    runOnUiThread {
                        label.text = VaultUi.size(done) + " of " + VaultUi.size(it.size)
                        if (it.size > 0) {
                            bar.isIndeterminate = false
                            bar.setProgressCompat((done * 1000 / it.size).toInt().coerceIn(0, 1000), true)
                        }
                    }
                }
            } catch (e: Exception) {
                err = e
            }
            runOnUiThread {
                try { d.dismiss() } catch (_: Exception) {}
                toast(if (err == null) "Exported. This copy is NOT encrypted — delete it when you're done." else "Export failed: ${err?.message}")
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vault)
        root = findViewById(R.id.container)
        title = findViewById(R.id.screenTitle)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        shieldIcon()
        if (!Vault.unlocked) return // onResume sends to the lock screen
        val id = intent.getStringExtra("id")
        if (id != null) {
            item = Vault.get(id)
            if (item == null) { finish(); return }
            kind = item!!.kind
        } else kind = intent.getStringExtra("new") ?: "password"
        build()
    }

    override fun onPause() {
        super.onPause()
        hideSeed?.invoke()
    }

    override fun onDestroy() {
        super.onDestroy()
        video?.stopPlayback()
        temp?.delete()
    }

    private fun build() {
        root.removeAllViews()
        val it = item
        when (kind) {
            "password" -> passwordForm(it)
            "seed" -> if (it == null) seedForm(null) else seedView(it)
            else -> fileView(it ?: run { finish(); return })
        }
    }

    private fun stamp(parent: LinearLayout, it: VaultItem?) {
        if (it == null) return
        val f = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        Ui.hint(parent, "Added ${f.format(Date(it.o.optLong("created")))}" +
            if (it.o.optLong("updated") > it.o.optLong("created") + 1000) " · changed ${f.format(Date(it.o.optLong("updated")))}" else "")
            .setPadding(0, Ui.dp(this, 14), 0, 0)
    }

    private fun iconButton(row: LinearLayout, icon: Int, desc: String, onClick: () -> Unit): ImageButton {
        val b = ImageButton(this)
        b.setImageResource(icon)
        b.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrAccent))
        b.background = null
        b.contentDescription = desc
        b.setOnClickListener { Ui.haptic(it); onClick() }
        row.addView(b, LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)).apply {
            gravity = Gravity.CENTER_VERTICAL; topMargin = Ui.dp(this@VaultItemActivity, 8)
        })
        return b
    }

    /** Field + buttons on one line. */
    private fun fieldRow(parent: LinearLayout, make: (LinearLayout) -> EditText): Pair<LinearLayout, EditText> {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        parent.addView(row, Ui.lp(this, 0))
        val e = make(row)
        e.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            topMargin = Ui.dp(this@VaultItemActivity, 8)
        }
        return row to e
    }

    /** "Folder" field with the existing folders as quick chips. */
    private fun folderField(parent: LinearLayout, current: String): EditText {
        Ui.hint(parent, "Folder (optional)").setPadding(0, Ui.dp(this, 10), 0, 0)
        val f = VaultUi.secretField(parent, "e.g. Bank, Work, Crypto", current, hidden = false)
        f.typeface = Typeface.DEFAULT
        val existing = Vault.folders()
        if (existing.isNotEmpty()) {
            val g = com.google.android.material.chip.ChipGroup(this)
            for (name in existing) {
                val chip = layoutInflater.inflate(R.layout.item_chip, g, false) as com.google.android.material.chip.Chip
                chip.text = name
                chip.isCheckable = false
                chip.setOnClickListener { f.setText(name) }
                g.addView(chip)
            }
            parent.addView(g, Ui.lp(this, 4))
        }
        return f
    }

    private fun confirmDelete(it: VaultItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete \"${it.title}\"?")
            .setMessage("It will be erased from the vault on this phone. This can't be undone.")
            .setPositiveButton("Delete") { _, _ ->
                Vault.delete(this, it)
                toast("Deleted")
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ================= PASSWORD =================

    private fun passwordForm(it: VaultItem?) {
        title.text = if (it == null) "New password" else it.title.ifBlank { "Password" }
        val card = Ui.card(root)
        Ui.hint(card, "Name")
        val name = VaultUi.secretField(card, "e.g. Gmail, Maybank, Lalamove", it?.title ?: "", hidden = false)
        name.typeface = Typeface.DEFAULT

        Ui.hint(card, "Username / email / phone").setPadding(0, Ui.dp(this, 10), 0, 0)
        val (userRow, user) = fieldRow(card) { VaultUi.secretField(it, "Username", this.item?.str("user") ?: "", hidden = false) }
        user.typeface = Typeface.DEFAULT
        iconButton(userRow, R.drawable.ic_copy, "Copy username") {
            if (user.text.isNotEmpty()) VaultUi.copy(this, "Username", user.text.toString())
        }

        Ui.hint(card, "Password").setPadding(0, Ui.dp(this, 10), 0, 0)
        val (passRow, pass) = fieldRow(card) { VaultUi.secretField(it, "Password", this.item?.str("pass") ?: "") }
        var shown = false
        iconButton(passRow, R.drawable.ic_eye, "Show password") {
            shown = !shown
            VaultUi.setHidden(pass, !shown)
        }
        iconButton(passRow, R.drawable.ic_copy, "Copy password") {
            if (pass.text.isNotEmpty()) VaultUi.copy(this, "Password", pass.text.toString())
        }
        Ui.button(card, "Generate a strong password", outlined = true) {
            pass.setText(VaultUi.generate())
            shown = true
            VaultUi.setHidden(pass, false)
        }

        Ui.hint(card, "Website or app (optional)").setPadding(0, Ui.dp(this, 10), 0, 0)
        val url = VaultUi.secretField(card, "e.g. gmail.com", it?.str("url") ?: "", hidden = false)
        url.typeface = Typeface.DEFAULT
        Ui.hint(card, "Notes (optional)").setPadding(0, Ui.dp(this, 10), 0, 0)
        val note = VaultUi.secretField(card, "PIN hints, security questions…", it?.str("note") ?: "", hidden = false, multi = true)
        note.typeface = Typeface.DEFAULT
        note.minLines = 2
        val folder = folderField(card, it?.str("folder") ?: "")

        Ui.button(root, "Save", icon = R.drawable.ic_lock) {
            if (name.text.isBlank() && user.text.isBlank()) {
                toast("Give it a name"); return@button
            }
            item = Vault.saveText(
                this, item, "password", mapOf(
                    "title" to name.text.toString().trim().ifBlank { user.text.toString().trim() },
                    "user" to user.text.toString().trim(),
                    "pass" to pass.text.toString(),
                    "url" to url.text.toString().trim(),
                    "note" to note.text.toString(),
                    "folder" to folder.text.toString().trim()
                )
            )
            toast("Saved")
            finish()
        }
        if (it != null) Ui.button(root, "Delete", outlined = true, icon = R.drawable.ic_delete) { confirmDelete(it) }
        stamp(root, it)
    }

    // ================= SEED PHRASE =================

    private fun words(s: String) = s.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun seedForm(it: VaultItem?) {
        title.text = if (it == null) "New seed phrase" else "Edit seed phrase"
        val card = Ui.card(root)
        Ui.hint(card, "Name")
        val name = VaultUi.secretField(card, "e.g. Trust Wallet, Ledger", it?.title ?: "", hidden = false)
        name.typeface = Typeface.DEFAULT
        Ui.hint(card, "Words, in order, separated by spaces").setPadding(0, Ui.dp(this, 10), 0, 0)
        val w = VaultUi.secretField(card, "word1 word2 word3 …", it?.str("words") ?: "", hidden = false, multi = true)
        w.minLines = 4
        w.gravity = Gravity.TOP or Gravity.START
        val count = Ui.text(card, "", 13f, attr = R.attr.mrText2)
        val check = Ui.text(card, "", 13f, attr = R.attr.mrText2)
        fun upd() {
            val list = words(w.text.toString())
            val n = list.size
            val ok = n in listOf(12, 15, 18, 21, 24)
            count.text = if (n == 0) "Usually 12 or 24 words" else "$n words" + if (ok) " ✓" else ""
            count.setTextColor(c(if (ok) R.attr.mrGood else R.attr.mrText2))
            val r = if (n > 0) Bip39.check(list) else null
            check.visibility = if (r == null) View.GONE else View.VISIBLE
            if (r != null) {
                check.text = when {
                    r.unknown.isNotEmpty() -> r.unknown.take(3).joinToString("\n") { (i, word) ->
                        "⚠️ Word ${i + 1} \"$word\" isn't a BIP39 word" + (r.suggestions[i]?.takeIf { it.isNotEmpty() }?.let { s -> " — did you mean ${s.joinToString(" / ")}?" } ?: "")
                    } + if (r.unknown.size > 3) "\n… and ${r.unknown.size - 3} more" else ""
                    r.checksumOk == true -> "✓ All words valid · checksum OK"
                    r.checksumOk == false -> "⚠️ Words are valid but the checksum doesn't match — a word may be wrong or in the wrong order"
                    else -> "✓ All words are BIP39 words"
                }
                check.setTextColor(c(if (r.unknown.isEmpty() && r.checksumOk != false) R.attr.mrGood else R.attr.mrWarn))
            }
        }
        w.doAfterTextChanged { upd() }
        upd()
        Ui.hint(card, "Your keyboard is told not to learn these words. The check above uses the standard BIP39 English list (most wallets). Some wallets use their own words — then the warning can be ignored.")
        val folder = folderField(card, it?.str("folder") ?: "")
        Ui.button(root, "Save", icon = R.drawable.ic_lock) {
            val list = words(w.text.toString())
            if (list.isEmpty()) { toast("Type the words first"); return@button }
            fun save() {
                Vault.saveText(this, item, "seed", mapOf("title" to name.text.toString().trim().ifBlank { "Seed phrase" }, "words" to list.joinToString(" "),
                    "folder" to folder.text.toString().trim()))
                w.setText("")
                toast("Saved")
                finish()
            }
            if (list.size !in listOf(12, 15, 18, 21, 24)) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("${list.size} words?")
                    .setMessage("Seed phrases usually have 12, 15, 18, 21 or 24 words. Save anyway?")
                    .setPositiveButton("Save") { _, _ -> save() }
                    .setNegativeButton("Check again", null)
                    .show()
            } else save()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun seedView(it: VaultItem) {
        title.text = it.title.ifBlank { "Seed phrase" }
        val list = words(it.str("words"))
        val card = Ui.card(root)
        Ui.hint(card, "${list.size} words · hidden")
        val grid = GridLayout(this)
        grid.columnCount = 3
        val cells = ArrayList<TextView>()
        list.forEachIndexed { i, _ ->
            val t = TextView(this)
            t.typeface = Typeface.MONOSPACE
            t.textSize = 15f
            t.setTextColor(c(R.attr.mrText))
            val p = Ui.dp(this, 8)
            t.setPadding(p, p, p, p)
            t.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(this@VaultItemActivity, 10).toFloat()
                setColor(c(R.attr.mrSurface2))
            }
            cells += t
            grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(i / 3), GridLayout.spec(i % 3, 1f)).apply {
                width = 0
                setMargins(Ui.dp(this@VaultItemActivity, 3), Ui.dp(this@VaultItemActivity, 3), Ui.dp(this@VaultItemActivity, 3), Ui.dp(this@VaultItemActivity, 3))
            })
        }
        fun show(on: Boolean) {
            list.forEachIndexed { i, w -> cells[i].text = "${i + 1}. " + if (on) w else "•••••" }
        }
        show(false)
        hideSeed = { show(false) }
        card.addView(grid, Ui.lp(this, 8))

        val hold = Ui.button(root, "Press and hold to show", icon = R.drawable.ic_eye) {}
        hold.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { Ui.haptic(v); show(true); v.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { show(false); v.isPressed = false }
            }
            true
        }
        val safe = Ui.card(root)
        Ui.text(safe, "🛡  Protected", 15f, bold = true, attr = R.attr.mrGood)
        Ui.text(safe, "• Screenshots and screen recording are blocked\n• No copy button, on purpose\n• Never saved or backed up without encryption\n• A paper copy kept offline is still the safest backup", 13.5f)
            .setPadding(0, Ui.dp(this, 4), 0, 0)
        Ui.button(root, "Edit", outlined = true, icon = R.drawable.ic_edit) {
            hideSeed = null
            root.removeAllViews()
            seedForm(it)
        }
        Ui.button(root, "Delete", outlined = true, icon = R.drawable.ic_delete) { confirmDelete(it) }
        stamp(root, it)
    }

    // ================= FILES =================

    private fun fileView(it: VaultItem) {
        title.text = it.title.ifBlank { it.fileName }
        val have = Vault.hasFile(this, it)
        val preview = LinearLayout(this)
        preview.orientation = LinearLayout.VERTICAL
        root.addView(preview, Ui.lp(this, 6))
        if (!have) {
            Ui.card(preview).also { c ->
                Ui.text(c, "File not on this phone", 15f, bold = true, attr = R.attr.mrWarn)
                Ui.hint(c, "This video was left out of the backup (Videos in backup was OFF). Only its name was restored.")
            }
        } else when {
            it.mime.startsWith("image/") -> showImage(preview, it)
            it.isVideo -> showVideo(preview, it)
            it.mime == "application/pdf" || it.fileName.endsWith(".pdf", true) -> showPdf(preview, it)
            (it.mime.startsWith("text/") || it.fileName.endsWith(".txt", true)) && it.size < 1_000_000 -> showText(preview, it)
            else -> Ui.card(preview).also { c ->
                Ui.text(c, "No preview for this file type", 15f, bold = true)
                Ui.hint(c, "Use Export to open it in another app. The exported copy is not encrypted.")
            }
        }
        val info = Ui.card(root)
        Ui.row(info, "File", it.fileName)
        Ui.row(info, "Size", VaultUi.size(it.size))
        Ui.row(info, "Type", it.fileName.substringAfterLast('.', "?").uppercase())

        Ui.button(root, "Rename", outlined = true, icon = R.drawable.ic_edit) { rename(it) }
        Ui.button(root, if (it.str("folder").isBlank()) "Move to a folder" else "Folder: ${it.str("folder")}", outlined = true, icon = R.drawable.ic_category) {
            val names = Vault.folders()
            val opts = names + listOf("＋ New folder…", "No folder")
            MaterialAlertDialogBuilder(this).setTitle("Folder").setItems(opts.toTypedArray()) { _, i ->
                when {
                    i < names.size -> { Vault.setFolder(this, it, names[i]); build() }
                    i == names.size -> {
                        val b = LinearLayout(this)
                        b.orientation = LinearLayout.VERTICAL
                        b.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0)
                        val f = VaultUi.secretField(b, "Folder name", "", hidden = false)
                        MaterialAlertDialogBuilder(this).setTitle("New folder").setView(b)
                            .setPositiveButton("OK") { _, _ -> if (f.text.isNotBlank()) { Vault.setFolder(this, it, f.text.toString()); build() } }
                            .setNegativeButton("Cancel", null).show()
                    }
                    else -> { Vault.setFolder(this, it, ""); build() }
                }
            }.show()
        }
        if (have) Ui.button(root, "Export (unencrypted copy)", outlined = true, icon = R.drawable.ic_download) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Export a copy?")
                .setMessage("The exported file is NOT encrypted. Anyone who opens that folder can see it. Delete it when you're done.")
                .setPositiveButton("Export") { _, _ -> stay(); exporter.launch(it.fileName) }
                .setNegativeButton("Cancel", null)
                .show()
        }
        Ui.button(root, "Delete", outlined = true, icon = R.drawable.ic_delete) { confirmDelete(it) }
        stamp(root, it)
    }

    private fun rename(it: VaultItem) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val f = VaultUi.secretField(box, "Name", it.title, hidden = false)
        f.typeface = Typeface.DEFAULT
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (f.text.isNotBlank()) {
                    Vault.rename(this, it, f.text.toString().trim())
                    title.text = it.title
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loading(parent: LinearLayout): TextView {
        val t = Ui.hint(parent, "Decrypting…")
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 30), 0, Ui.dp(this, 30))
        return t
    }

    private fun showImage(parent: LinearLayout, it: VaultItem) {
        val wait = loading(parent)
        val iv = ImageView(this)
        iv.adjustViewBounds = true
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        parent.addView(iv, Ui.lp(this, 0))
        val maxPx = resources.displayMetrics.widthPixels * 2
        Thread {
            val bmp: Bitmap? = try {
                val bytes = Vault.readBytes(this, it)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var s = 1
                while (o.outWidth / (s * 2) >= maxPx || o.outHeight / (s * 2) >= maxPx * 2) s *= 2
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                val deg = try { ExifInterface(bytes.inputStream()).rotationDegrees } catch (_: Exception) { 0 }
                bytes.fill(0)
                b?.let { x -> Vault.rotate(x, deg) }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (bmp == null) wait.text = "Couldn't open this photo" else {
                    parent.removeView(wait)
                    iv.setImageBitmap(bmp)
                }
            }
        }.start()
    }

    private fun showVideo(parent: LinearLayout, it: VaultItem) {
        val box = FrameLayout(this)
        box.setBackgroundColor(Color.BLACK)
        val h = (resources.displayMetrics.heightPixels * 0.55).toInt()
        parent.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        val thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.FIT_CENTER
        Thread {
            val b = Vault.thumb(this, it)
            if (b != null) runOnUiThread { thumb.setImageBitmap(b) }
        }.start()
        box.addView(thumb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val play = MaterialButton(this)
        play.text = "Play"
        play.setIconResource(R.drawable.ic_play)
        box.addView(play, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        play.setOnClickListener { _ ->
            val (d, bar, label) = progressBox("Opening video…")
            Thread {
                var f: File? = null
                var err: Exception? = null
                try {
                    f = Vault.tempCopy(this, it) { done ->
                        runOnUiThread {
                            label.text = VaultUi.size(done) + " of " + VaultUi.size(it.size)
                            if (it.size > 0) {
                                bar.isIndeterminate = false
                                bar.setProgressCompat((done * 1000 / it.size).toInt().coerceIn(0, 1000), true)
                            }
                        }
                    }
                } catch (e: Exception) {
                    err = e
                }
                runOnUiThread {
                    try { d.dismiss() } catch (_: Exception) {}
                    if (isDestroyed) return@runOnUiThread
                    val file = f
                    if (file == null) { toast("Couldn't open the video: ${err?.message}"); return@runOnUiThread }
                    temp = file
                    box.removeAllViews()
                    val vv = VideoView(this)
                    video = vv
                    box.addView(vv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                    val mc = MediaController(this)
                    mc.setAnchorView(vv)
                    vv.setMediaController(mc)
                    vv.setVideoPath(file.absolutePath)
                    vv.setOnPreparedListener { vv.start() }
                }
            }.start()
        }
    }

    private fun showPdf(parent: LinearLayout, it: VaultItem) {
        val wait = loading(parent)
        val width = resources.displayMetrics.widthPixels - Ui.dp(this, 36)
        Thread {
            val pages = ArrayList<Bitmap>()
            var total = 0
            var err: String? = null
            try {
                val f = Vault.tempCopy(this, it)
                temp = f
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { r ->
                        total = r.pageCount
                        for (i in 0 until minOf(r.pageCount, 30)) {
                            r.openPage(i).use { pg ->
                                val h = (width.toFloat() * pg.height / pg.width).toInt().coerceAtLeast(1)
                                val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                                b.eraseColor(Color.WHITE)
                                pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pages += b
                            }
                        }
                    }
                }
                f.delete()
            } catch (e: Exception) {
                err = e.message
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (err != null) { wait.text = "Couldn't open this PDF. Use Export instead."; return@runOnUiThread }
                parent.removeView(wait)
                for (b in pages) {
                    val iv = ImageView(this)
                    iv.adjustViewBounds = true
                    iv.setImageBitmap(b)
                    parent.addView(iv, Ui.lp(this, 8))
                }
                if (total > 30) Ui.hint(parent, "Showing the first 30 of $total pages. Export to see all.")
            }
        }.start()
    }

    private fun showText(parent: LinearLayout, it: VaultItem) {
        val card = Ui.card(parent)
        val t = Ui.text(card, "Decrypting…", 14f)
        t.typeface = Typeface.MONOSPACE
        t.setTextIsSelectable(false)
        Thread {
            val s = try { String(Vault.readBytes(this, it)) } catch (e: Exception) { "Couldn't open this file" }
            runOnUiThread { if (!isDestroyed) t.text = s }
        }.start()
    }
}
