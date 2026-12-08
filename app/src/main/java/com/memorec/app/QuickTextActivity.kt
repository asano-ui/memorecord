package com.memorec.app

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class QuickTextActivity : AppCompatActivity() {

    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_text)
        input = findViewById(R.id.input)

        findViewById<View>(R.id.scrim).setOnClickListener { finish() }
        findViewById<View>(R.id.btnCancel).setOnClickListener { finish() }
        findViewById<View>(R.id.btnSave).setOnClickListener { save(send = false) }
        findViewById<View>(R.id.btnSend).setOnClickListener { save(send = true) }
        input.requestFocus()
    }

    private fun save(send: Boolean) {
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            input.error = "Type something first"
            return
        }
        val memo = MemoDb(this).insert(Memo(type = MemoType.TEXT, text = text))
        if (send) ShareUtil.send(this, memo)
        else Toast.makeText(this, "Text memo saved", Toast.LENGTH_SHORT).show()
        finish()
    }
}
