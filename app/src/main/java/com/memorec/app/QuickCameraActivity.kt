package com.memorec.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File

/** Photo memo (and, via [QuickVideoActivity], video memo). */
open class QuickCameraActivity : QuickBaseActivity() {

    protected open val isVideo = false

    protected var mediaPath: String? = null
    private lateinit var card: View
    private lateinit var preview: ImageView
    private lateinit var note: EditText
    private var busy = false

    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            if (ok) onCaptured() else discard()
        }

    private val takeVideo = registerForActivityResult(CaptureShortVideo()) { ok ->
        if (ok && (mediaPath?.let { File(it).length() } ?: 0) > 0) onCaptured() else discard()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_camera)
        card = findViewById(R.id.card)
        preview = findViewById(R.id.preview)
        note = findViewById(R.id.note)
        mediaPath = savedInstanceState?.getString("path")

        setupExtras { action -> save(action) }
        onBackPressedDispatcher.addCallback(this) { onCancel() }

        val scan = findViewById<View>(R.id.btnScan)
        if (isVideo) {
            findViewById<TextView>(R.id.title).text = "// VIDEO MEMO"
            scan.visibility = View.GONE
            findViewById<View>(R.id.playIcon).visibility = View.VISIBLE
            preview.setOnClickListener { openMedia() }
        } else {
            scan.setOnClickListener { scanReceipt() }
        }

        if (savedInstanceState == null) launchCamera()
        else if (mediaPath != null && File(mediaPath!!).length() > 0) showPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("path", mediaPath)
    }

    private fun launchCamera() {
        val ext = if (isVideo) "mp4" else "jpg"
        val prefix = if (isVideo) "video" else "photo"
        val f = File(MemoDb.memoDir(this), "${prefix}_${System.currentTimeMillis()}.$ext")
        mediaPath = f.absolutePath
        val uri = ShareUtil.uriFor(this, f.absolutePath)
        try {
            if (isVideo) takeVideo.launch(uri) else takePicture.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show()
            discard()
        }
    }

    private fun onCaptured() {
        val p = mediaPath ?: return discard()
        if (!isVideo && Prefs.stamp(this)) {
            // Phase 4: burn date/time/GPS into the photo, in the background
            busy = true
            card.visibility = View.VISIBLE
            Thread {
                ImageUtil.stamp(p, location)
                runOnUiThread {
                    busy = false
                    if (!isFinishing) showPreview()
                }
            }.start()
        } else showPreview()
    }

    private fun showPreview() {
        val p = mediaPath ?: return discard()
        preview.setImageBitmap(if (isVideo) ImageUtil.videoThumb(p) else ImageUtil.loadThumb(p, 1000))
        card.visibility = View.VISIBLE
    }

    private fun openMedia() {
        val p = mediaPath ?: return
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(ShareUtil.uriFor(this, p), "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {
            Toast.makeText(this, "No video player found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scanReceipt() {
        val p = mediaPath ?: return
        Toast.makeText(this, "Reading receipt…", Toast.LENGTH_SHORT).show()
        OcrUtil.scan(this, p) { text, amount ->
            if (isFinishing) return@scan
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "No text found in this photo", Toast.LENGTH_LONG).show()
                return@scan
            }
            val cats = Categories.all(this)
            val money = cats.firstOrNull { it.name.equals("Money", true) } ?: cats.firstOrNull { it.kind == Categories.EXPENSE }
            if (money != null) selectCategory(money.name)
            if (amount != null) {
                setAmount(amount)
                if (note.text.isBlank()) note.setText("Receipt " + ShareUtil.money(amount))
                Toast.makeText(this, "Found total: " + ShareUtil.money(amount), Toast.LENGTH_LONG).show()
            } else {
                if (note.text.isBlank()) note.setText(text.lines().take(3).joinToString(" "))
                Toast.makeText(this, "Couldn't find a total, please type it in", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun save(action: Action) {
        if (busy) {
            Toast.makeText(this, "Adding date stamp…", Toast.LENGTH_SHORT).show()
            return
        }
        val p = mediaPath ?: return discard()
        val type = if (isVideo) MemoType.VIDEO else MemoType.PHOTO
        val dur = if (isVideo) ImageUtil.mediaDuration(p) else 0L
        mediaPath = null
        complete(Memo(type = type, text = note.text.toString().trim(), path = p, durationMs = dur), action)
    }

    private fun discard() {
        mediaPath?.let { File(it).delete() }
        mediaPath = null
        finish()
    }

    override fun onCancel() = discard()
}

/** Video memo: same screen as photo, recording up to 30 seconds. */
class QuickVideoActivity : QuickCameraActivity() {
    override val isVideo = true
}

/** Opens the camera app in video mode with a 30 s limit, saving to our file. */
class CaptureShortVideo : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: Context, input: Uri): Intent =
        Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, input)
            .putExtra(MediaStore.EXTRA_DURATION_LIMIT, 30)
            .putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean =
        resultCode == android.app.Activity.RESULT_OK
}
