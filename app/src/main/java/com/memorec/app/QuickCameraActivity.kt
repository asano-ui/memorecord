package com.memorec.app

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class QuickCameraActivity : AppCompatActivity() {

    private var photoPath: String? = null
    private lateinit var card: View
    private lateinit var preview: ImageView
    private lateinit var note: EditText

    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            if (ok) showPreview() else discard()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_camera)
        card = findViewById(R.id.card)
        preview = findViewById(R.id.preview)
        note = findViewById(R.id.note)
        photoPath = savedInstanceState?.getString("path")

        findViewById<View>(R.id.btnCancel).setOnClickListener { discard() }
        findViewById<View>(R.id.btnSave).setOnClickListener { save(send = false) }
        findViewById<View>(R.id.btnSend).setOnClickListener { save(send = true) }
        onBackPressedDispatcher.addCallback(this) { discard() }

        if (savedInstanceState == null) launchCamera()
        else if (photoPath != null && File(photoPath!!).length() > 0) showPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("path", photoPath)
    }

    private fun launchCamera() {
        val f = File(MemoDb.memoDir(this), "photo_${System.currentTimeMillis()}.jpg")
        photoPath = f.absolutePath
        try {
            takePicture.launch(ShareUtil.uriFor(this, f.absolutePath))
        } catch (e: Exception) {
            Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show()
            discard()
        }
    }

    private fun showPreview() {
        val p = photoPath ?: return discard()
        preview.setImageBitmap(ImageUtil.loadThumb(p, 1000))
        card.visibility = View.VISIBLE
    }

    private fun save(send: Boolean) {
        val p = photoPath ?: return discard()
        val memo = MemoDb(this).insert(
            Memo(type = MemoType.PHOTO, text = note.text.toString().trim(), path = p)
        )
        photoPath = null
        if (send) ShareUtil.send(this, memo)
        else Toast.makeText(this, "Photo memo saved", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun discard() {
        photoPath?.let { File(it).delete() }
        photoPath = null
        finish()
    }
}
