package com.memorec.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.RemoteViews
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

/** "Ask Memo Rec": chat with Gemini about your memos, tasks and money. */
class AssistantActivity : ThemedActivity() {

    private lateinit var body: LinearLayout
    private var chat: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null
    private var busy = false
    private var setupShowing = false
    private var keyField: EditText? = null

    private val history by lazy { Ai.loadHistory(this) }
    /** Opened by voice (tile, widget, floating button): answers are read aloud. */
    private var voiceMode = false

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { if (it.isNotBlank()) send(it) }
    }

    private fun listen() {
        Tts.stop()
        try { speech.launch(Speech.intent(this, "Ask Memo Rec")) }
        catch (x: Exception) { Toast.makeText(this, "Speech-to-text isn't available", Toast.LENGTH_SHORT).show() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(savedNull = true)
    }

    private fun handleIntent(savedNull: Boolean) {
        if (!Ai.ready(this) || !savedNull) return
        intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { intent.action == Intent.ACTION_SEND && it.isNotBlank() }?.let { shared ->
            send("Turn this message into tasks, reminders or expenses if there are any, and tell me briefly what you found:\n\n$shared", show = "📩 " + shared.take(200))
            return
        }
        intent.getStringExtra("ask")?.let { send(it); return }
        if (intent.getBooleanExtra("voice", false)) { voiceMode = true; listen() }
    }

    override fun onPause() {
        super.onPause()
        if (isFinishing) Tts.stop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.fitsSystemWindows = true
        setContentView(root)
        layoutInflater.inflate(R.layout.top_bar, root, true)
        findViewById<TextView>(R.id.screenTitle).text = "✨ Ask Memo Rec"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        val action = findViewById<ImageButton>(R.id.btnAction)
        action.visibility = View.VISIBLE
        action.setImageResource(R.drawable.ic_more)
        action.setOnClickListener {
            val opts = arrayOf("🧹  Clear chat",
                if (Ai.speakAnswers(this)) "🔊  Read answers aloud: ON" else "🔇  Read answers aloud: OFF",
                if (Ai.autoAdd(this)) "⚡  Add tasks straight away: ON" else "✋  Add tasks straight away: OFF",
                "🔑  Change API key")
            MaterialAlertDialogBuilder(this).setItems(opts) { _, i ->
                when (i) {
                    0 -> { history.clear(); Ai.saveHistory(this, history); build() }
                    1 -> { Prefs.setBool(this, "ai_speak", !Ai.speakAnswers(this)); if (!Ai.speakAnswers(this)) Tts.stop() }
                    2 -> Prefs.setBool(this, "ai_auto", !Ai.autoAdd(this))
                    else -> { setupShowing = true; showSetup() }
                }
            }.show()
        }
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        build()
        handleIntent(savedInstanceState == null)
    }

    private fun build() {
        if (!Ai.ready(this)) showSetup() else showChat()
    }

    // ================= setup =================

    private fun showSetup() {
        setupShowing = true
        body.removeAllViews()
        val sv = ScrollView(this)
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 18)
        c.setPadding(p, Ui.dp(this, 6), p, p)
        sv.addView(c)
        body.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        Ui.text(c, "Free AI with your own Google key", 20f, bold = true).setPadding(0, Ui.dp(this, 6), 0, 0)
        Ui.hint(c, "Takes about 2 minutes. Free, no credit card. · Percuma, tak perlu kad kredit.")

        val s1 = Ui.card(c)
        Ui.text(s1, "1  Get your free key · Dapatkan key", 15.5f, bold = true)
        Ui.hint(s1, "Sign in with Google, tap \"Create API key\", then tap Copy.\nLog masuk Google, tekan \"Create API key\", kemudian tekan Copy.")
        Ui.button(s1, "Open Google AI Studio", icon = R.drawable.ic_share) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Ai.KEY_PAGE))) }
            catch (e: Exception) { Toast.makeText(this, "No browser found", Toast.LENGTH_LONG).show() }
        }

        val s2 = Ui.card(c)
        Ui.text(s2, "2  Come back here · Kembali ke sini", 15.5f, bold = true)
        Ui.hint(s2, "Memo Rec notices the copied key and asks to use it. Or paste it below.\nMemo Rec akan kesan key yang disalin. Atau tampal di bawah.")
        val f = Ui.field(s2, "Paste key (starts with AQ. or AIza)", "") {}
        f.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        f.imeOptions = f.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        keyField = f

        val s3 = Ui.card(c)
        Ui.text(s3, "3  Test · Uji", 15.5f, bold = true)
        Ui.button(s3, "Save & test key", icon = R.drawable.ic_add) { saveKey(f.text.toString()) }
        if (Ai.ready(this)) Ui.button(s3, "Remove my key", outlined = true) {
            Ai.setKey(this, null); Toast.makeText(this, "Key removed", Toast.LENGTH_SHORT).show(); showSetup()
        }

        val priv = Ui.card(c)
        Ui.text(priv, "🔒 Privacy", 15f, bold = true)
        Ui.hint(priv, "• The key is locked in your phone's security chip — only you have it.\n" +
            "• Your memos, tasks and money are sent to Google only when you ask a question.\n" +
            "• On the free plan Google may use what you send to improve its products. Don't ask about things you want fully private.\n" +
            "• The secret vault is never sent.")
    }

    private fun saveKey(raw: String) {
        val k = raw.trim()
        if (!Ai.looksLikeKey(k)) { Toast.makeText(this, "That doesn't look like a Gemini key (it starts with AQ. or AIza)", Toast.LENGTH_LONG).show(); return }
        Ai.setKey(this, k)
        val d = MaterialAlertDialogBuilder(this).setMessage("Testing your key…").setCancelable(false).show()
        Thread {
            val problem = Ai.test(this)
            runOnUiThread {
                d.dismiss()
                if (problem == null) {
                    Toast.makeText(this, "✓ Key works! Ask me anything.", Toast.LENGTH_LONG).show()
                    setupShowing = false
                    showChat()
                } else {
                    MaterialAlertDialogBuilder(this).setTitle("Key didn't work").setMessage(problem).setPositiveButton("OK", null).show()
                    if (problem.contains("key", true)) Ai.setKey(this, null)
                }
            }
        }.start()
    }

    /** Copied the key in the browser and came back: offer to use it. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !setupShowing) return
        val text = try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) { null } ?: return
        if (!Ai.looksLikeKey(text) || text == Ai.key(this) || keyField?.text?.toString() == text) return
        keyField?.setText(text)
        MaterialAlertDialogBuilder(this).setTitle("Use this key?")
            .setMessage("Found a Gemini key you copied: ${text.take(8)}…${text.takeLast(4)}")
            .setPositiveButton("Use it") { _, _ -> saveKey(text) }
            .setNegativeButton("No", null).show()
    }

    // ================= chat =================

    private fun showChat() {
        setupShowing = false
        body.removeAllViews()
        val sv = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 14)
        list.setPadding(p, Ui.dp(this, 6), p, p)
        sv.addView(list)
        body.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        chat = list
        scroll = sv

        if (history.isEmpty()) {
            bubble("Hi! Ask me about your memos, tasks or spending, or tell me what to remind you. " +
                "e.g. \"Berapa aku belanja minyak bulan ni?\" or \"Esok kena ambil barang Roger pukul 3, lepas tu bayar bil TNB\".", false)
        } else history.forEach { bubble(it.text, it.fromUser) }

        // quick questions
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val chips = LinearLayout(this)
        chips.setPadding(p, Ui.dp(this, 4), p, Ui.dp(this, 4))
        hs.addView(chips)
        body.addView(hs)
        for (q in Ai.suggestions(this)) {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = q
            b.textSize = 12.5f
            b.setOnClickListener { send(q.substringAfter(' ')) }
            chips.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dp(this@AssistantActivity, 6) })
        }

        // input row
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 6), Ui.dp(this, 8))
        val e = Ui.field(row, "Ask or tell me something…", "") {}
        e.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        e.maxLines = 4
        e.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        input = e
        fun icon(res: Int, desc: String, go: () -> Unit) {
            val b = ImageButton(this)
            b.setImageResource(res)
            b.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrAccent))
            b.background = null
            b.contentDescription = desc
            b.setOnClickListener { Ui.haptic(it); go() }
            row.addView(b, LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)))
        }
        icon(R.drawable.ic_mic, "Speak") { voiceMode = true; listen() }
        icon(R.drawable.ic_send, "Send") { e.text.toString().trim().takeIf { it.isNotEmpty() }?.let { send(it) } }
        body.addView(row)
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubble(text: String, mine: Boolean): TextView {
        val list = chat ?: throw IllegalStateException()
        val t = TextView(this)
        t.text = text
        t.textSize = 15f
        t.setTextIsSelectable(true)
        t.setTextColor(c(if (mine) R.attr.mrOnAccent else R.attr.mrText))
        val p = Ui.dp(this, 12)
        t.setPadding(p, Ui.dp(this, 9), p, Ui.dp(this, 9))
        t.background = GradientDrawable().apply {
            cornerRadius = Ui.dp(this@AssistantActivity, 16).toFloat()
            setColor(if (mine) c(R.attr.mrAccent) else c(R.attr.mrSurface2))
        }
        list.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            topMargin = Ui.dp(this@AssistantActivity, 6)
            if (mine) marginStart = Ui.dp(this@AssistantActivity, 48) else marginEnd = Ui.dp(this@AssistantActivity, 32)
        })
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
        return t
    }

    private fun send(q: String, show: String = q) {
        if (busy || chat == null) return
        busy = true
        input?.setText("")
        bubble(show, true)
        val thinking = bubble("…", false)
        val past = history.toList()
        history += Ai.Turn(true, q)
        Thread {
            val res = try { Result.success(Ai.ask(this, past, q)) } catch (e: Exception) { Result.failure(e) }
            runOnUiThread {
                busy = false
                if (isFinishing) return@runOnUiThread
                chat?.removeView(thinking)
                res.onSuccess { a ->
                    history += Ai.Turn(false, a.reply)
                    Ai.saveHistory(this, history)
                    bubble(a.reply, false)
                    if (a.actions.isNotEmpty()) actionsCard(a.actions)
                    if (voiceMode && Ai.speakAnswers(this)) Tts.speak(this, a.reply.replace(Regex("[*#•]"), " ") +
                        if (a.actions.isNotEmpty() && Ai.autoAdd(this)) ". Dah dibuat." else "")
                }.onFailure { e ->
                    history.removeAt(history.size - 1)
                    bubble("⚠️ " + (e.message ?: "Something went wrong"), false)
                    if (voiceMode && Ai.speakAnswers(this)) Tts.speak(this, e.message ?: "Error")
                }
            }
        }.start()
    }

    /** Suggested tasks / expenses / memos, each added only when you tap. */
    private fun actionsCard(actions: List<JSONObject>) {
        val list = chat ?: return
        val card = Ui.card(list)
        val auto = Ai.autoAdd(this)
        val edits = actions.any { Ai.isEdit(it) }
        Ui.text(card, if (auto) "✓ Done" else if (edits) "Do these?" else "Add these?", 14f, bold = true)
        val buttons = mutableListOf<Pair<MaterialButton, String>>()
        val undos = mutableListOf<() -> Unit>()
        for (a in actions) {
            val r = LinearLayout(this)
            r.gravity = Gravity.CENTER_VERTICAL
            card.addView(r, Ui.lp(this, 6))
            val t = TextView(this)
            t.text = Ai.describe(this, a)
            t.setTextColor(c(R.attr.mrText))
            t.textSize = 14f
            r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            val doLabel = if (Ai.isEdit(a)) "Do it" else "Add"
            var myUndo: (() -> Unit)? = null
            fun run(quiet: Boolean) {
                val (msg, undo) = try { Ai.apply(this, a) } catch (e: Exception) { CrashLog.report(this, "AI action ${a.optString("type")}", e); ("Couldn't do it: ${e.message}") to null }
                myUndo = undo
                if (undo != null) undos += undo
                b.text = if (undo != null) "Undo" else "✕"
                b.isEnabled = undo != null
                if (!quiet || undo == null) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            b.text = doLabel
            b.setOnClickListener {
                val u = myUndo
                if (u == null) run(false) else {
                    try { u() } catch (e: Exception) {}
                    undos.remove(u); myUndo = null
                    b.text = doLabel; Toast.makeText(this, "Undone", Toast.LENGTH_SHORT).show()
                }
            }
            buttons += b to doLabel
            r.addView(b)
            if (auto || a.optString("type") == "open") run(quiet = true)
        }
        if (actions.size > 1) {
            if (auto) Ui.button(card, "Undo all", outlined = true) {
                undos.toList().reversed().forEach { try { it() } catch (e: Exception) {} }; undos.clear()
                buttons.forEach { (b, l) -> b.text = l; b.isEnabled = true }
                Toast.makeText(this, "Undone", Toast.LENGTH_SHORT).show()
            }
            else Ui.button(card, "Do all") { buttons.filter { (b, l) -> b.text == l }.forEach { it.first.performClick() } }
        }
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }
}


/** Quick Settings tile: ✨ Ask AI (starts listening). */
class AiTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val i = Intent(this, AssistantActivity::class.java).putExtra("voice", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 19, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else legacy(i)
    }

    @Suppress("DEPRECATION")
    private fun legacy(i: Intent) = startActivityAndCollapse(i)
}

/** 1×1 home-screen button: tap and talk to the AI. */
class AiWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pi = PendingIntent.getActivity(ctx, 8200,
            Intent(ctx, AssistantActivity::class.java).putExtra("voice", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_ai)
            v.setOnClickPendingIntent(R.id.waRoot, pi)
            mgr.updateAppWidget(id, v)
        }
    }
}
