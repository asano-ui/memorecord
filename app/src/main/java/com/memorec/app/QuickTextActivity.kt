package com.memorec.app

import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

class QuickTextActivity : QuickBaseActivity() {

    private lateinit var input: EditText

    private val dictate = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) {
            val cur = input.text.toString()
            input.setText(if (cur.isBlank()) text else "$cur $text")
            input.setSelection(input.text.length)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_text)
        input = findViewById(R.id.input)

        setupExtras { action -> save(action) }
        findViewById<View>(R.id.btnDictate).setOnClickListener {
            val i = Speech.intent(this, "Speak your memo")
            try {
                dictate.launch(i)
            } catch (e: Exception) {
                Toast.makeText(this, "Speech-to-text isn't available on this phone", Toast.LENGTH_LONG).show()
            }
        }
        // templates button next to Speak
        val speak = findViewById<View>(R.id.btnDictate)
        (speak.parent as? android.widget.LinearLayout)?.let { head ->
            val t = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            t.text = "Template"
            t.setOnClickListener {
                Templates.pick(this, input.text.toString()) { tpl ->
                    input.setText(tpl)
                    input.setSelection(input.text.indexOf(": ").let { i -> if (i >= 0) i + 2 else input.text.length })
                }
            }
            head.addView(t, head.indexOfChild(speak), android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dp(this@QuickTextActivity, 6) })
        }
        // live hint when a date is found in the text
        val hint = android.widget.TextView(this)
        hint.textSize = 13f
        hint.setTextColor(c(R.attr.mrAccent))
        hint.visibility = View.GONE
        hint.setPadding(0, Ui.dp(this, 6), 0, 0)
        (input.parent as? android.view.ViewGroup)?.let { p -> p.addView(hint, p.indexOfChild(input) + 1) }
        hint.setOnClickListener {
            smartDates = false
            hint.visibility = View.GONE
            android.widget.Toast.makeText(this, "OK, no reminder from the text", android.widget.Toast.LENGTH_SHORT).show()
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!smartDates || !Prefs.smartDates(this@QuickTextActivity) || remindAt > 0) { hint.visibility = View.GONE; return }
                val t = TaskParser.parse(s?.toString() ?: "")
                hint.visibility = if (t == null) View.GONE else View.VISIBLE
                if (t != null) hint.text = "⏰ Task: " + Reminders.format(t) + "   ✕ tap to ignore"
            }
        })
        input.requestFocus()
    }

    private fun save(action: Action) {
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            input.error = "Type something first"
            return
        }
        complete(Memo(type = MemoType.TEXT, text = text, task = intent.getBooleanExtra("task", false)), action)
    }
}
