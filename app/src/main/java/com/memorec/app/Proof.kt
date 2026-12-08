package com.memorec.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.location.Location
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.button.MaterialButton
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Proof-of-delivery: photos + recipient + signature + time + GPS, saved as one PDF. */
class ProofActivity : ThemedActivity() {

    private val photos = mutableListOf<String>()
    private var pendingPhoto: String? = null
    private var location: Location? = null
    private lateinit var row: LinearLayout
    private lateinit var signature: SignatureView
    private lateinit var recipient: EditText
    private lateinit var note: EditText
    private var busy = false

    private val take = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = pendingPhoto
        pendingPhoto = null
        if (ok && p != null && File(p).length() > 0) {
            photos += p
            showPhotos()
        } else p?.let { File(it).delete() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_proof)
        findViewById<TextView>(R.id.screenTitle).text = "Proof of delivery"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        row = findViewById(R.id.photoRow)
        signature = findViewById(R.id.signature)
        recipient = findViewById(R.id.recipient)
        note = findViewById(R.id.note)
        savedInstanceState?.getStringArrayList("photos")?.let { photos += it }
        pendingPhoto = savedInstanceState?.getString("pending")

        findViewById<View>(R.id.btnAddPhoto).setOnClickListener { addPhoto() }
        findViewById<View>(R.id.btnClear).setOnClickListener { signature.clear() }
        findViewById<View>(R.id.btnMakePdf).setOnClickListener { save(false) }
        findViewById<View>(R.id.btnMakeSend).setOnClickListener { save(true) }

        val locText = findViewById<TextView>(R.id.proofLoc)
        if (LocationHelper.hasPermission(this)) {
            locText.text = "📍 getting location…"
            LocationHelper.fetch(this) { l ->
                val cur = location
                if (cur == null || l.accuracy <= cur.accuracy || l.time - cur.time > 30_000) {
                    location = l
                    locText.text = String.format(Locale.US, "📍 %.5f, %.5f (±%.0fm)", l.latitude, l.longitude, l.accuracy)
                }
            }
        } else locText.text = "📍 location off"
        showPhotos()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("photos", ArrayList(photos))
        outState.putString("pending", pendingPhoto)
    }

    private fun addPhoto() {
        if (photos.size >= 3) {
            Toast.makeText(this, "Up to 3 photos", Toast.LENGTH_SHORT).show(); return
        }
        val f = File(MemoDb.memoDir(this), "proofimg_${System.currentTimeMillis()}.jpg")
        pendingPhoto = f.absolutePath
        try {
            take.launch(ShareUtil.uriFor(this, f.absolutePath))
        } catch (e: Exception) {
            Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPhotos() {
        row.removeAllViews()
        for (p in photos) {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setImageBitmap(ImageUtil.loadThumb(p, 300))
            iv.setOnLongClickListener {
                photos.remove(p); File(p).delete(); showPhotos(); true
            }
            row.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 100), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginEnd = Ui.dp(this@ProofActivity, 8)
            })
        }
        if (photos.isEmpty()) {
            val t = TextView(this)
            t.text = "No photos yet (long-press a photo to remove it)"
            t.setTextColor(c(R.attr.mrText2))
            row.addView(t)
        }
    }

    private fun save(send: Boolean) {
        if (busy) return
        if (photos.isEmpty() && signature.isEmpty()) {
            Toast.makeText(this, "Add a photo or a signature first", Toast.LENGTH_LONG).show()
            return
        }
        busy = true
        val who = recipient.text.toString().trim()
        val n = note.text.toString().trim()
        val sig = if (signature.isEmpty()) null else signature.bitmap()
        val loc = location
        val pics = photos.toList()
        findViewById<MaterialButton>(R.id.btnMakePdf).text = "Making PDF…"
        Thread {
            val pdf = try {
                ProofPdf.make(this, pics, who, n, sig, loc)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                busy = false
                findViewById<MaterialButton>(R.id.btnMakePdf).text = "Save proof PDF"
                if (pdf == null) {
                    Toast.makeText(this, "Couldn't make the PDF", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                pics.forEach { File(it).delete() }
                photos.clear()
                val text = buildString {
                    append("Proof of delivery")
                    if (who.isNotEmpty()) append(" · received by ").append(who)
                    if (n.isNotEmpty()) append("\n").append(n)
                }
                val memo = MemoDb(this).insert(
                    Memo(type = MemoType.PROOF, text = text, path = pdf.absolutePath, lat = loc?.latitude, lng = loc?.longitude)
                )
                Toast.makeText(this, "Proof saved", Toast.LENGTH_SHORT).show()
                if (send) ShareUtil.send(this, memo)
                finish()
            }
        }.start()
    }
}

object ProofPdf {
    fun make(ctx: Context, photos: List<String>, who: String, note: String, sig: Bitmap?, loc: Location?): File {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val c = page.canvas
        val m = 36f
        val green = Color.rgb(34, 197, 94)

        val bar = Paint().apply { color = Color.rgb(15, 23, 42) }
        c.drawRect(0f, 0f, 595f, 86f, bar)
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 22f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText("PROOF OF DELIVERY", m, 48f, title)
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green; textSize = 11f }
        c.drawText("Generated by Memo Rec", m, 68f, sub)

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(100, 116, 139); textSize = 10f }
        val value = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42); textSize = 13f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        var y = 116f
        fun field(l: String, v: String) {
            c.drawText(l.uppercase(Locale.US), m, y, label)
            c.drawText(v, m, y + 17f, value)
            y += 40f
        }
        field("Date & time", SimpleDateFormat("EEEE, d MMMM yyyy · h:mm:ss a", Locale.ENGLISH).format(Date()))
        field("Received by", who.ifBlank { "—" })
        if (note.isNotBlank()) field("Note", note.take(80))
        field(
            "Location",
            if (loc != null) String.format(Locale.US, "%.6f, %.6f (±%.0f m)  %s", loc.latitude, loc.longitude, loc.accuracy,
                LocationHelper.mapsUrl(loc.latitude, loc.longitude))
            else "Not available"
        )

        // photos
        if (photos.isNotEmpty()) {
            val gap = 10f
            val w = (595f - 2 * m - gap * 2) / 3f
            var x = m
            for (p in photos.take(3)) {
                val bmp = ImageUtil.loadThumb(p, 900) ?: continue
                val h = (w * bmp.height / bmp.width).coerceAtMost(300f)
                val dst = RectF(x, y, x + w, y + h)
                c.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
                x += w + gap
            }
            y += 310f
        }

        // signature
        c.drawText("SIGNATURE", m, y, label)
        val box = RectF(m, y + 8f, m + 280f, y + 128f)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(203, 213, 225); strokeWidth = 1f }
        c.drawRoundRect(box, 8f, 8f, border)
        if (sig != null) {
            val scale = minOf((box.width() - 16) / sig.width, (box.height() - 16) / sig.height)
            val sw = sig.width * scale
            val sh = sig.height * scale
            val dst = RectF(box.centerX() - sw / 2, box.centerY() - sh / 2, box.centerX() + sw / 2, box.centerY() + sh / 2)
            c.drawBitmap(sig, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        c.drawText(who.ifBlank { " " }, m, y + 146f, value)

        doc.finishPage(page)
        val f = File(MemoDb.memoDir(ctx), "proof_${System.currentTimeMillis()}.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** First page as a picture for the memo list. */
    fun thumb(path: String, width: Int = 600): Bitmap? = try {
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val h = width * p.height / p.width
                    val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    } catch (e: Exception) {
        null
    }
}

/** Finger signature pad. */
class SignatureView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 23, 42)
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var empty = true

    fun isEmpty() = empty

    fun clear() {
        path.reset(); empty = true; invalidate()
    }

    fun bitmap(): Bitmap {
        val b = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        c.drawPath(path, paint)
        return b
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(path, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> path.moveTo(e.x, e.y)
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.historySize) path.lineTo(e.getHistoricalX(i), e.getHistoricalY(i))
                path.lineTo(e.x, e.y)
                empty = false
            }
            MotionEvent.ACTION_UP -> {
                path.lineTo(e.x, e.y); empty = false; performClick()
            }
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
