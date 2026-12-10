package com.memorec.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.tabs.TabLayout
import java.util.concurrent.Executors
import javax.crypto.Cipher

/** Every vault screen: screenshots blocked, locks as soon as you leave the vault. */
abstract class VaultBaseActivity : ThemedActivity() {
    protected open val needsUnlock = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onStart() {
        super.onStart()
        Vault.visible++
    }

    override fun onResume() {
        super.onResume()
        Vault.staying = false
        if (needsUnlock && !Vault.unlocked) {
            startActivity(
                Intent(this, VaultActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        Vault.visible = (Vault.visible - 1).coerceAtLeast(0)
        if (Vault.visible == 0 && !isChangingConfigurations && !Vault.staying) Vault.lock(this)
    }

    /** Call before opening a file picker etc. so the vault stays open. */
    fun stay() {
        Vault.staying = true
    }

    /** Runs slow work (password stretching, big files) with a small "please wait" box. */
    protected fun <T> slow(msg: String, work: () -> T, done: (T?, Exception?) -> Unit) {
        val d = MaterialAlertDialogBuilder(this).setMessage(msg).setCancelable(false).show()
        Thread {
            var r: T? = null
            var err: Exception? = null
            try {
                r = work()
            } catch (e: Exception) {
                err = e
            }
            runOnUiThread {
                try { d.dismiss() } catch (_: Exception) {}
                if (Vault.visible == 0 && Vault.unlocked && !Vault.staying) Vault.lock(this)
                if (!isFinishing && !isDestroyed) done(r, err)
            }
        }.start()
    }

    /** Dialog with a progress bar. Returns (dialog, bar, label). */
    protected fun progressBox(title: String): Triple<androidx.appcompat.app.AlertDialog, LinearProgressIndicator, TextView> {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 22)
        box.setPadding(p, Ui.dp(this, 8), p, 0)
        val label = Ui.text(box, "", 13f, attr = R.attr.mrText2)
        val bar = LinearProgressIndicator(this)
        bar.max = 1000
        bar.isIndeterminate = true
        box.addView(bar, Ui.lp(this, 8))
        val d = MaterialAlertDialogBuilder(this).setTitle(title).setView(box).setCancelable(false).show()
        return Triple(d, bar, label)
    }

    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Small "screenshots blocked" icon in the top bar. */
    protected fun shieldIcon() {
        val action = findViewById<View>(R.id.btnAction) ?: return
        val bar = action.parent as? LinearLayout ?: return
        if (bar.findViewWithTag<View>("noshot") != null) return
        val iv = ImageView(this)
        iv.tag = "noshot"
        iv.setImageResource(R.drawable.ic_no_screenshot)
        iv.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrText2))
        iv.contentDescription = "Screenshots blocked"
        val pad = Ui.dp(this, 12)
        iv.setPadding(pad, pad, pad, pad)
        iv.setOnClickListener { toast("Screenshots and screen recording are blocked in the vault to keep it safe.") }
        bar.addView(iv, bar.indexOfChild(action), LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)))
    }
}

/** Shared bits for vault screens. */
object VaultUi {
    private val main = Handler(Looper.getMainLooper())
    private var clearJob: Runnable? = null

    /** Text field for secrets: no keyboard learning, no autofill. */
    fun secretField(parent: LinearLayout, hint: String, value: String = "", hidden: Boolean = true, multi: Boolean = false): EditText {
        val e = Ui.field(parent, hint, value) {}
        setHidden(e, hidden, multi)
        e.imeOptions = e.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return e
    }

    fun setHidden(e: EditText, hidden: Boolean, multi: Boolean = false) {
        val sel = e.selectionEnd
        e.inputType = when {
            multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hidden -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        e.typeface = Typeface.MONOSPACE
        if (sel >= 0) e.setSelection(sel.coerceAtMost(e.text.length))
    }

    fun chars(e: EditText): CharArray {
        val t = e.text
        return CharArray(t.length) { t[it] }
    }

    /** Copies a secret, marks it sensitive (hidden in Android 13+ preview) and clears it after 30 s. */
    fun copy(c: Context, label: String, text: String) {
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        cm.setPrimaryClip(clip)
        clearJob?.let { main.removeCallbacks(it) }
        val app = c.applicationContext
        clearJob = Runnable {
            val m = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            try {
                if (Build.VERSION.SDK_INT >= 28) m.clearPrimaryClip() else m.setPrimaryClip(ClipData.newPlainText("", ""))
            } catch (_: Exception) {
            }
        }.also { main.postDelayed(it, 30_000) }
        Toast.makeText(c, "$label copied · clipboard clears in 30 s", Toast.LENGTH_SHORT).show()
    }

    fun size(b: Long): String = when {
        b >= 1L shl 30 -> String.format("%.1f GB", b / 1073741824.0)
        b >= 1L shl 20 -> String.format("%.1f MB", b / 1048576.0)
        b >= 1024 -> String.format("%.0f KB", b / 1024.0)
        else -> "$b B"
    }

    /** Strong random password for the generator button. */
    fun generate(len: Int = 18): String {
        val set = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%&*?-_"
        val r = java.security.SecureRandom()
        return String(CharArray(len) { set[r.nextInt(set.length)] })
    }
}

/** Fingerprint for the vault. "strong" = key in the security chip, "weak" = phone check only. */
object VaultFinger {
    fun available(c: Context): String {
        val bm = BiometricManager.from(c)
        return when {
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS -> "strong"
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS -> "weak"
            else -> ""
        }
    }

    private fun prompt(a: FragmentActivity, title: String, cipher: Cipher?, ok: (Cipher?) -> Unit, fail: (String) -> Unit) {
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                ok(result.cryptoObject?.cipher)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_CANCELED
                fail(if (cancelled) "" else errString.toString())
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle("Secret vault")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(
                if (cipher != null) BiometricManager.Authenticators.BIOMETRIC_STRONG
                else BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .build()
        val p = BiometricPrompt(a, ContextCompat.getMainExecutor(a), cb)
        if (cipher != null) p.authenticate(info, BiometricPrompt.CryptoObject(cipher)) else p.authenticate(info)
    }

    /** Turns fingerprint on (vault must exist). */
    fun enable(a: FragmentActivity, done: (Boolean, String?) -> Unit) {
        when (available(a)) {
            "strong" -> {
                val cipher = try {
                    VaultCrypto.newFingerKey()
                    VaultCrypto.fingerCipher(null)
                } catch (e: Exception) {
                    null
                }
                if (cipher == null) {
                    weak(a, done)
                    return
                }
                prompt(a, "Confirm your fingerprint", cipher, { ci ->
                    try {
                        val c = ci ?: throw IllegalStateException()
                        val iv = c.iv
                        val token = c.doFinal(VaultCrypto.random(32))
                        Vault.setFinger(a, "strong", iv, token)
                        done(true, null)
                    } catch (e: Exception) {
                        done(false, "Fingerprint setup failed")
                    }
                }, { done(false, it) })
            }
            "weak" -> weak(a, done)
            else -> done(false, "Set up a fingerprint in your phone's settings first")
        }
    }

    private fun weak(a: FragmentActivity, done: (Boolean, String?) -> Unit) {
        prompt(a, "Confirm your fingerprint", null, {
            Vault.setFinger(a, "weak")
            done(true, null)
        }, { done(false, it) })
    }

    /** Fingerprint check before the password. [fail]'s flag = fingerprints changed, use recovery code. */
    fun check(a: FragmentActivity, ok: () -> Unit, fail: (String, Boolean) -> Unit) {
        when (Vault.fingerMode(a)) {
            "strong" -> {
                val cipher = try {
                    VaultCrypto.fingerCipher(Vault.fingerIv(a))
                } catch (e: KeyPermanentlyInvalidatedException) {
                    fail("Fingerprints on this phone changed. Unlock with your recovery code, then turn fingerprint on again.", true)
                    return
                } catch (e: Exception) {
                    fail("Fingerprint key not found. Unlock with your recovery code.", true)
                    return
                }
                prompt(a, "Unlock secret vault", cipher, { ci ->
                    try {
                        ci!!.doFinal(Vault.fingerToken(a))
                        ok()
                    } catch (e: Exception) {
                        fail("Fingerprint check failed", false)
                    }
                }, { fail(it, false) })
            }
            "weak" -> prompt(a, "Unlock secret vault", null, { ok() }, { fail(it, false) })
            else -> ok()
        }
    }
}

class VaultActivity : VaultBaseActivity() {
    override val needsUnlock = false

    private lateinit var root: LinearLayout
    private lateinit var tabsHolder: LinearLayout
    private lateinit var scroll: NestedScrollView
    private lateinit var fab: FloatingActionButton
    private lateinit var title: TextView
    private lateinit var action: ImageButton
    private var screen = ""
    private var setupPw: CharArray? = null
    private var setupFinger = false
    private var agreedAt = 0L
    private val loader = Executors.newSingleThreadExecutor()

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importAll(uris)
    }
    private var camFile: java.io.File? = null
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> camDone(ok) }
    private val takeVideo = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { ok -> camDone(ok) }
    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { Vault.setBreakIn(this, true); toast("Break-in photo is ON") } else toast("Camera permission is needed for this")
    }

    private fun camDone(ok: Boolean) {
        val f = camFile ?: return
        if (!ok || !f.exists() || f.length() == 0L) { f.delete(); return }
        importAll(listOf(AppFiles.uri(this, f)), cleanup = f)
    }

    private fun shoot(video: Boolean) {
        val dir = java.io.File(cacheDir, "vcam").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val f = java.io.File(dir, (if (video) "Video_" else "Photo_") + stamp + if (video) ".mp4" else ".jpg")
        camFile = f
        stay()
        try {
            if (video) takeVideo.launch(AppFiles.uri(this, f)) else takePhoto.launch(AppFiles.uri(this, f))
        } catch (e: Exception) {
            Vault.staying = false
            toast("No camera app found")
        }
    }

    companion object {
        var tab = 0
        var query = ""
        var folder = ""
        var problemsOnly = false
        val TABS = listOf("password" to "Passwords", "photo" to "Photos", "doc" to "Docs", "seed" to "Seeds")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vault)
        root = findViewById(R.id.container)
        tabsHolder = findViewById(R.id.tabsHolder)
        scroll = findViewById(R.id.scroll)
        fab = findViewById(R.id.fab)
        title = findViewById(R.id.screenTitle)
        action = findViewById(R.id.btnAction)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        title.text = "Secret vault"
        shieldIcon()
    }

    override fun onResume() {
        super.onResume()
        when {
            !Vault.exists(this) -> if (!screen.startsWith("setup")) showIntro()
            !Vault.unlocked -> showLock()
            else -> showHome()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        loader.shutdownNow()
    }

    private fun clear(name: String) {
        screen = name
        root.removeAllViews()
        tabsHolder.removeAllViews()
        fab.visibility = View.GONE
        action.visibility = View.GONE
        scroll.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
        scroll.scrollTo(0, 0)
    }

    private fun bigIcon(res: Int) {
        val iv = ImageView(this)
        iv.setImageResource(res)
        iv.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrAccent))
        root.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@VaultActivity, 24)
        })
    }

    private fun center(t: TextView): TextView {
        t.gravity = Gravity.CENTER
        return t
    }

    // =============== SETUP ===============

    private fun showIntro() {
        clear("setup1")
        bigIcon(R.drawable.ic_lock)
        center(Ui.text(root, "Your secret vault", 22f, bold = true)).setPadding(0, Ui.dp(this, 10), 0, 0)
        center(Ui.hint(root, "Passwords, photos, documents and crypto seed phrases, locked with AES-256 encryption."))

        Ui.heading(root, "Please read before you start")
        val card = Ui.card(root)
        val points = listOf(
            "📵  Screenshots and screen recording are blocked on every vault screen to protect you. The vault also looks blank in your recent apps.",
            "🔑  You'll create a password and get a recovery code. Write the code on paper and keep it somewhere safe.",
            "⚠️  If you lose both your password and your recovery code, nobody can open your vault — not even the developer.",
            "📱  No app can be 100% safe on a phone that is rooted or has malware. Keep your phone clean and updated.",
            "🌱  For crypto seed phrases, a paper copy kept offline is still the safest backup.",
            "⚖️  Memo Rec is provided as is, without any warranty. You are responsible for keeping your password and recovery code safe. The developer is not liable for any loss of data, funds or crypto assets, including loss caused by bugs, crashes, data corruption or other internal issues in the app."
        )
        for (p in points) Ui.text(card, p, 14f).setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6))

        val agree = Ui.button(root, "Scroll to the end to agree") {
            agreedAt = System.currentTimeMillis()
            showPassword()
        }
        agree.isEnabled = false
        fun check() {
            if (!scroll.canScrollVertically(1) && !agree.isEnabled) {
                agree.isEnabled = true
                agree.text = "I agree"
            }
        }
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> check() })
        scroll.post { check() }
        Ui.button(root, "Not now", outlined = true) { finish() }
    }

    private fun showPassword() {
        clear("setup2")
        val canFinger = VaultFinger.available(this) != ""
        Ui.heading(root, "Create your vault password")
        val card = Ui.card(root)
        val minHint = Ui.hint(card, "")
        val pw = VaultUi.secretField(card, "Password")
        val pw2 = VaultUi.secretField(card, "Type it again")
        Ui.switch(card, "Show password", false) { show ->
            VaultUi.setHidden(pw, !show); VaultUi.setHidden(pw2, !show)
        }
        setupFinger = canFinger
        fun minLen() = if (setupFinger) 6 else 10
        fun updateHint() {
            minHint.text = "At least ${minLen()} characters. Letters, numbers and symbols are all fine — longer is safer."
        }
        if (canFinger) {
            Ui.switch(card, "Also require fingerprint", true) { setupFinger = it; updateHint() }
            Ui.hint(card, "Both your password and your fingerprint will be needed to open the vault.")
        } else {
            Ui.hint(card, "This phone has no fingerprint set up, so the vault uses a password only. That's why it must be at least 10 characters.")
        }
        updateHint()
        Ui.button(root, "Next") {
            val a = VaultUi.chars(pw)
            val b = VaultUi.chars(pw2)
            when {
                a.size < minLen() -> toast("Password needs at least ${minLen()} characters")
                !a.contentEquals(b) -> toast("The two passwords don't match")
                else -> {
                    setupPw?.fill(' ')
                    setupPw = a
                    b.fill(' ')
                    pw.setText(""); pw2.setText("")
                    showCode()
                    return@button
                }
            }
            a.fill(' '); b.fill(' ')
        }
    }

    private fun codeCard(code: String) {
        val card = Ui.card(root, hero = true)
        val groups = code.split('-')
        val t = TextView(this)
        t.text = groups.take(3).joinToString("  ") + "\n" + groups.drop(3).joinToString("  ")
        t.typeface = Typeface.MONOSPACE
        t.textSize = 21f
        t.letterSpacing = 0.06f
        t.gravity = Gravity.CENTER
        t.setLineSpacing(Ui.dp(this, 6).toFloat(), 1f)
        t.setTextColor(c(R.attr.mrHeroText))
        t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14))
        card.addView(t)
    }

    private fun showCode() {
        clear("setup3")
        val code = Vault.pendingCode ?: VaultCrypto.newRecoveryCode().also { Vault.pendingCode = it }
        Ui.heading(root, "Your recovery code")
        codeCard(code)
        val warn = Ui.card(root)
        Ui.text(warn, "✍️  Write this on paper now", 16f, bold = true, attr = R.attr.mrWarn)
        Ui.text(warn, "• It opens your vault if you forget your password, and on a new phone.\n• It is shown only once.\n• Don't keep it in photos, notes, chats or email.", 14f)
            .setPadding(0, Ui.dp(this, 4), 0, 0)
        val next = Ui.button(root, "Next") { showVerify(code) }
        next.isEnabled = false
        val cb = CheckBox(this)
        cb.text = "I've written it down on paper"
        cb.setTextColor(c(R.attr.mrText))
        cb.setOnCheckedChangeListener { _, on -> next.isEnabled = on }
        root.addView(cb, root.indexOfChild(next), Ui.lp(this, 10))
    }

    private fun showVerify(code: String) {
        clear("setup4")
        Ui.heading(root, "Check your paper")
        val card = Ui.card(root)
        Ui.text(card, "Type group 4 of your recovery code (the first group on the second line).", 14f)
        val f = VaultUi.secretField(card, "4 characters", hidden = false)
        Ui.button(root, "Create vault", icon = R.drawable.ic_lock) {
            val want = code.split('-')[3]
            if (VaultCrypto.normalizeCode(f.text.toString()) != want) {
                toast("That doesn't match. Check what you wrote on paper.")
                return@button
            }
            create(code)
        }
        Ui.button(root, "Show the code again", outlined = true) { showCode() }
    }

    private fun create(code: String) {
        val pw = setupPw ?: run { showPassword(); return }
        slow("Creating your vault…", {
            Vault.create(this, pw, code, agreedAt)
        }) { _, err ->
            pw.fill(' ')
            setupPw = null
            if (err != null) {
                toast("Couldn't create the vault: ${err.message}")
                showIntro()
                return@slow
            }
            Vault.pendingCode = null
            if (setupFinger) {
                VaultFinger.enable(this) { ok, msg ->
                    if (!ok) toast("Fingerprint not turned on${msg?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}. You can turn it on later from the ⋮ menu.")
                    showHome()
                }
            } else showHome()
        }
    }

    // =============== LOCK ===============

    private fun showLock() {
        clear("lock")
        query = ""; folder = ""; problemsOnly = false
        bigIcon(R.drawable.ic_lock)
        center(Ui.text(root, "Vault locked", 22f, bold = true)).setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6))
        val finger = Vault.fingerMode(this) != ""
        center(Ui.hint(root, if (finger) "Password and fingerprint needed" else "Enter your vault password"))
        val card = Ui.card(root)
        val pw = VaultUi.secretField(card, "Password")
        pw.imeOptions = pw.imeOptions or EditorInfo.IME_ACTION_DONE
        val status = Ui.text(card, "", 13f, attr = R.attr.mrBad)
        status.visibility = View.GONE

        fun showStatus() {
            val n = Vault.fails(this)
            val wait = Vault.waitSeconds(this)
            val parts = mutableListOf<String>()
            if (n > 0) parts += if (Vault.wipeOnFail(this)) "Wrong password. ${Vault.MAX_TRIES - n} tries left before the vault is erased."
            else "Wrong tries: $n"
            if (wait > 0) parts += "Try again in $wait s."
            status.text = parts.joinToString("\n")
            status.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        }
        showStatus()

        val unlock = Ui.button(root, if (finger) "Unlock" else "Unlock", icon = if (finger) R.drawable.ic_fingerprint else R.drawable.ic_lock) {
            val wait = Vault.waitSeconds(this)
            if (wait > 0) { toast("Too many wrong tries. Wait $wait s."); showStatus(); return@button }
            if (pw.text.isEmpty()) { toast("Enter your password"); return@button }
            VaultFinger.check(this, ok = {
                val chars = VaultUi.chars(pw)
                slow("Unlocking…", { Vault.unlockPassword(this, chars) }) { r, err ->
                    chars.fill(' ')
                    when {
                        err != null -> toast("Couldn't open the vault: ${err.message}")
                        r == Vault.Unlock.OK -> {
                            pw.setText("")
                            Vault.resetFails(this)
                            query = ""; folder = ""; problemsOnly = false
                            showHome()
                            if (!Vault.decoy && IntruderCam.count(this) > 0) showIntruders()
                        }
                        r == Vault.Unlock.USE_RECOVERY -> {
                            toast("This phone can't read the password lock. Use your recovery code.")
                            askCode(false)
                        }
                        else -> wrongTry { showStatus() }
                    }
                }
            }, fail = { msg, useCode ->
                if (msg.isNotBlank()) toast(msg)
                if (useCode) askCode(true)
            })
        }
        pw.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) { unlock.performClick(); true } else false
        }
        Ui.button(root, "Use recovery code", outlined = true) { askCode(false) }
        center(Ui.hint(root, "Forgot your password? Your recovery code opens the vault and lets you set a new one."))
            .setPadding(0, Ui.dp(this, 10), 0, 0)
    }

    private fun wrongTry(refresh: () -> Unit) {
        val n = Vault.addFail(this)
        if (n >= 3 && Vault.breakIn(this)) IntruderCam.capture(this)
        if (Vault.wipeOnFail(this) && n >= Vault.MAX_TRIES) {
            Vault.wipe(this)
            MaterialAlertDialogBuilder(this)
                .setTitle("Vault erased")
                .setMessage("There were ${Vault.MAX_TRIES} wrong tries, so everything in the secret vault was erased from this phone. A backup on Google Drive can still be restored with your password or recovery code.")
                .setPositiveButton("OK") { _, _ -> showIntro() }
                .setCancelable(false)
                .show()
            return
        }
        toast("Wrong password")
        refresh()
    }

    /** Recovery code -> unlock -> must set a new password. */
    private fun askCode(fingerChanged: Boolean) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        Ui.hint(box, "24 characters from your paper. Dashes and spaces don't matter.")
        val f = VaultUi.secretField(box, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", hidden = false)
        f.inputType = f.inputType or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        MaterialAlertDialogBuilder(this)
            .setTitle("Recovery code")
            .setView(box)
            .setPositiveButton("Unlock") { _, _ ->
                val code = f.text.toString()
                if (Vault.waitSeconds(this) > 0) { toast("Too many wrong tries. Wait ${Vault.waitSeconds(this)} s."); return@setPositiveButton }
                slow("Checking code…", { Vault.unlockCode(this, code) }) { ok, err ->
                    when {
                        err != null -> toast("Couldn't open the vault: ${err.message}")
                        ok == true -> {
                            Vault.resetFails(this)
                            if (fingerChanged) Vault.setFinger(this, "")
                            newPasswordDialog(force = true)
                        }
                        else -> wrongTry { showLock() }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun newPasswordDialog(force: Boolean) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val min = if (Vault.fingerMode(this) != "") 6 else 10
        Ui.hint(box, "At least $min characters.")
        val a = VaultUi.secretField(box, "New password")
        val b = VaultUi.secretField(box, "Type it again")
        val d = MaterialAlertDialogBuilder(this)
            .setTitle(if (force) "Set a new password" else "Change password")
            .setView(box)
            .setPositiveButton("Save", null)
            .setCancelable(!force)
            .apply { if (!force) setNegativeButton("Cancel", null) }
            .show()
        d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val x = VaultUi.chars(a)
            val y = VaultUi.chars(b)
            when {
                x.size < min -> toast("At least $min characters")
                !x.contentEquals(y) -> toast("The two passwords don't match")
                else -> {
                    d.dismiss()
                    y.fill(' ')
                    slow("Saving new password…", { Vault.changePassword(this, x) }) { _, err ->
                        x.fill(' ')
                        if (err != null) toast("Couldn't save: ${err.message}") else toast("New password saved")
                        if (Vault.unlocked) {
                            showHome()
                            if (force && Vault.fingerMode(this) == "" && VaultFinger.available(this) != "") offerFinger()
                        }
                    }
                    return@setOnClickListener
                }
            }
            x.fill(' '); y.fill(' ')
        }
    }

    private fun offerFinger() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Fingerprint")
            .setMessage("Turn on fingerprint again for the vault?")
            .setPositiveButton("Turn on") { _, _ ->
                VaultFinger.enable(this) { ok, msg -> toast(if (ok) "Fingerprint on" else msg?.takeIf { it.isNotBlank() } ?: "Fingerprint not turned on") }
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    // =============== HOME ===============

    private fun showHome() {
        if (!Vault.unlocked) { showLock(); return }
        val keepScroll = screen == "home"
        val y = scroll.scrollY
        clear("home")
        action.visibility = View.VISIBLE
        action.setImageResource(R.drawable.ic_more)
        action.setOnClickListener { menu() }

        val tabs = TabLayout(this)
        tabs.setBackgroundColor(0)
        tabs.setSelectedTabIndicatorColor(c(R.attr.mrAccent))
        tabs.setTabTextColors(c(R.attr.mrText2), c(R.attr.mrAccent))
        tabs.tabMode = TabLayout.MODE_FIXED
        for ((kind, label) in TABS) {
            val n = Vault.count(kind)
            tabs.addTab(tabs.newTab().setText(if (n > 0) "$label $n" else label))
        }
        tabs.getTabAt(tab)?.select()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) { tab = t.position; root.post { showHome() } }
            override fun onTabUnselected(t: TabLayout.Tab) {}
            override fun onTabReselected(t: TabLayout.Tab) {}
        })
        tabsHolder.addView(tabs)

        val kind = TABS[tab].first
        val all = Vault.list(kind)
        fab.visibility = View.VISIBLE
        fab.setOnClickListener { add(kind) }

        if (all.isEmpty()) {
            val hint = when (kind) {
                "password" -> "No passwords yet. Tap + to add one."
                "photo" -> "No photos or videos yet. Tap + to take one, or move them in from your gallery."
                "doc" -> "No documents yet. Tap + to add a PDF, Word, Excel or any other file."
                else -> "No seed phrases yet. Tap + to add one.\nTip: keep a paper copy too."
            }
            center(Ui.hint(root, hint)).setPadding(0, Ui.dp(this, 40), 0, 0)
            return
        }

        // search
        val search = VaultUi.secretField(root, "🔎 Search", query, hidden = false)
        search.typeface = Typeface.DEFAULT
        search.setSingleLine()

        // folders
        val folders = all.map { it.str("folder").trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
        if (folder.isNotEmpty() && folder !in folders) folder = ""
        val listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        lateinit var render: () -> Unit
        if (folders.isNotEmpty()) {
            val hs = android.widget.HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            val g = com.google.android.material.chip.ChipGroup(this)
            g.isSingleLine = true
            g.isSingleSelection = true
            g.isSelectionRequired = true
            val ids = HashMap<Int, String>()
            for (f in listOf("") + folders) {
                val chip = layoutInflater.inflate(R.layout.item_chip, g, false) as com.google.android.material.chip.Chip
                chip.id = View.generateViewId()
                chip.text = if (f.isEmpty()) "All" else "📁 $f"
                ids[chip.id] = f
                g.addView(chip)
                if (f == folder) chip.isChecked = true
            }
            g.setOnCheckedStateChangeListener { _, sel -> folder = sel.firstOrNull()?.let { ids[it] } ?: ""; render() }
            hs.addView(g)
            root.addView(hs, Ui.lp(this, 6))
        }

        // password health
        val reused = if (kind == "password") PwHealth.reused(all) else emptySet()
        if (kind == "password") {
            val weak = all.count { PwHealth.weak(it) }
            val card = Ui.card(root)
            if (weak == 0 && reused.isEmpty()) {
                Ui.text(card, "🛡  Password health: all good", 14.5f, bold = true, attr = R.attr.mrGood)
            } else {
                Ui.text(card, "⚠️  Password health: " + listOfNotNull(
                    weak.takeIf { it > 0 }?.let { "$it weak" }, reused.size.takeIf { it > 0 }?.let { "$it reused" }
                ).joinToString(" · "), 14.5f, bold = true, attr = R.attr.mrWarn)
                Ui.hint(card, "Weak = short or easy to guess. Reused = the same password on more than one account. Tap to " +
                    (if (problemsOnly) "show all." else "show only these."))
                card.setOnClickListener { problemsOnly = !problemsOnly; showHome() }
            }
        }
        root.addView(listBox)

        render = {
            listBox.removeAllViews()
            val q = query.trim().lowercase()
            val shown = all.filter { it ->
                (folder.isEmpty() || it.str("folder").trim() == folder) &&
                    (q.isEmpty() || listOf(it.title, it.str("user"), it.str("url"), it.str("note"), it.fileName, it.str("folder"))
                        .any { s -> s.lowercase().contains(q) }) &&
                    (!problemsOnly || kind != "password" || PwHealth.weak(it) || it.id in reused)
            }
            if (shown.isEmpty()) center(Ui.hint(listBox, "Nothing matches.")).setPadding(0, Ui.dp(this, 24), 0, 0)
            else when (kind) {
                "photo" -> grid(shown, listBox)
                else -> for (it in shown) row(it, listBox, when {
                    kind != "password" -> ""
                    PwHealth.weak(it) && it.id in reused -> "⚠️ weak · reused · "
                    PwHealth.weak(it) -> "⚠️ weak · "
                    it.id in reused -> "⚠️ reused · "
                    else -> ""
                })
            }
        }
        render()
        search.doAfterTextChanged { query = it?.toString() ?: ""; render() }
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) }
    }

    private fun open(item: VaultItem) {
        stay()
        startActivity(Intent(this, VaultItemActivity::class.java).putExtra("id", item.id))
    }

    private fun add(kind: String) {
        when (kind) {
            "password", "seed" -> {
                stay()
                startActivity(Intent(this, VaultItemActivity::class.java).putExtra("new", kind))
            }
            "photo" -> MaterialAlertDialogBuilder(this).setTitle("Add photos & videos")
                .setItems(arrayOf("📷  Take a photo (goes straight into the vault)", "🎥  Record a video (straight into the vault)", "🖼  From gallery / files")) { _, i ->
                    when (i) {
                        0 -> shoot(false)
                        1 -> shoot(true)
                        else -> { stay(); picker.launch(arrayOf("image/*", "video/*")) }
                    }
                }.show()
            else -> { stay(); picker.launch(arrayOf("*/*")) }
        }
    }

    private fun row(item: VaultItem, parent: LinearLayout = root, warn: String = "") {
        val card = Ui.card(parent)
        val line = LinearLayout(this)
        line.gravity = Gravity.CENTER_VERTICAL
        val icon = ImageView(this)
        icon.setImageResource(
            when (item.kind) {
                "password" -> R.drawable.ic_key
                "seed" -> R.drawable.ic_seed
                else -> R.drawable.ic_doc
            }
        )
        icon.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrAccent))
        val ip = Ui.dp(this, 9)
        icon.setPadding(ip, ip, ip, ip)
        icon.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Ui.soft(c(R.attr.mrAccent), 36))
        }
        line.addView(icon, LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = item.title.ifBlank { "Untitled" }
        t.textSize = 16f
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.setTextColor(c(R.attr.mrText))
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        texts.addView(t)
        val sub = TextView(this)
        sub.textSize = 13f
        sub.setTextColor(c(R.attr.mrText2))
        sub.maxLines = 1
        sub.ellipsize = android.text.TextUtils.TruncateAt.END
        sub.text = warn + (if (item.str("folder").isNotBlank()) "📁 ${item.str("folder")} · " else "") + when (item.kind) {
            "password" -> item.str("user").ifBlank { item.str("url") }.ifBlank { "••••••••" }
            "seed" -> "${item.str("words").trim().split(Regex("\\s+")).count { it.isNotBlank() }} words · hidden"
            else -> VaultUi.size(item.size) + " · " + item.fileName.substringAfterLast('.', "file").uppercase() +
                if (!Vault.hasFile(this, item)) " · not in backup" else ""
        }
        texts.addView(sub)
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = Ui.dp(this@VaultActivity, 12)
        })
        if (item.kind == "password" && item.str("pass").isNotEmpty()) {
            val copy = ImageButton(this)
            copy.setImageResource(R.drawable.ic_copy)
            copy.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrText2))
            copy.background = null
            copy.contentDescription = "Copy password"
            copy.setOnClickListener { Ui.haptic(it); VaultUi.copy(this, "Password", item.str("pass")) }
            line.addView(copy, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
        }
        card.addView(line)
        card.setOnClickListener { Ui.haptic(it); open(item) }
    }

    private fun grid(items: List<VaultItem>, parent: LinearLayout = root) {
        val gap = Ui.dp(this, 6)
        val size = (resources.displayMetrics.widthPixels - Ui.dp(this, 36) - gap * 2) / 3
        var row: LinearLayout? = null
        items.forEachIndexed { i, item ->
            if (i % 3 == 0) {
                row = LinearLayout(this).also { parent.addView(it, Ui.lp(this, if (i == 0) 12 else 0).apply { bottomMargin = gap }) }
            }
            val cell = FrameLayout(this)
            cell.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(this@VaultActivity, 10).toFloat()
                setColor(c(R.attr.mrSurface2))
            }
            cell.clipToOutline = true
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            cell.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val cached = Vault.cachedThumb(item.id)
            if (cached != null) iv.setImageBitmap(cached) else {
                iv.setImageResource(if (item.isVideo) R.drawable.ic_video else R.drawable.ic_camera)
                iv.scaleType = ImageView.ScaleType.CENTER_INSIDE
                iv.imageTintList = android.content.res.ColorStateList.valueOf(c(R.attr.mrText2))
                loader.execute {
                    val b = Vault.thumb(this, item)
                    if (b != null) runOnUiThread {
                        iv.imageTintList = null
                        iv.scaleType = ImageView.ScaleType.CENTER_CROP
                        iv.setImageBitmap(b)
                    }
                }
            }
            if (item.isVideo) {
                val badge = TextView(this)
                val d = item.o.optLong("durMs")
                badge.text = "▶ " + if (d > 0) ShareUtil.formatDuration(d) else "video"
                badge.textSize = 11f
                badge.setTextColor(0xFFFFFFFF.toInt())
                badge.setShadowLayer(4f, 0f, 1f, 0xCC000000.toInt())
                val bp = Ui.dp(this, 6)
                badge.setPadding(bp, bp, bp, bp)
                cell.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
            }
            cell.setOnClickListener { Ui.haptic(it); open(item) }
            row?.addView(cell, LinearLayout.LayoutParams(size, size).apply { if (i % 3 > 0) marginStart = gap })
        }
    }

    private fun importAll(uris: List<Uri>, cleanup: java.io.File? = null) {
        if (!Vault.unlocked) return
        val kind = if (tab == 1) "photo" else "doc"
        val (d, bar, label) = progressBox("Encrypting…")
        Thread {
            var ok = 0
            val errors = mutableListOf<String>()
            uris.forEachIndexed { i, uri ->
                try {
                    Vault.importFile(this, uri, kind) { done, total ->
                        runOnUiThread {
                            label.text = "File ${i + 1} of ${uris.size} · ${VaultUi.size(done)}" + if (total > 0) " of ${VaultUi.size(total)}" else ""
                            if (total > 0) {
                                bar.isIndeterminate = false
                                bar.setProgressCompat((done * 1000 / total).toInt().coerceIn(0, 1000), true)
                            }
                        }
                    }
                    ok++
                } catch (e: Exception) {
                    errors += e.message ?: "A file failed"
                }
            }
            cleanup?.delete()
            runOnUiThread {
                try { d.dismiss() } catch (_: Exception) {}
                if (isFinishing || isDestroyed) return@runOnUiThread
                showHome()
                if (cleanup != null) { if (ok > 0) toast("Saved in the vault only — not in your gallery."); return@runOnUiThread }
                val msg = StringBuilder()
                if (ok > 0) msg.append("$ok file(s) are now encrypted in the vault.\n\nThe originals are still in your ${if (kind == "photo") "gallery" else "files"}. Delete them there if you don't want a copy outside the vault.")
                if (errors.isNotEmpty()) msg.append("\n\nNot added:\n• " + errors.joinToString("\n• "))
                MaterialAlertDialogBuilder(this).setTitle(if (ok > 0) "Added" else "Not added").setMessage(msg.toString().trim())
                    .setPositiveButton("OK", null).show()
            }
        }.start()
    }

    // =============== MENU ===============

    private fun menu() {
        val finger = Vault.fingerMode(this) != ""
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        opts += "🔒  Lock now" to { Vault.lock(this); showLock() }
        opts += "🔑  Change password" to { confirmPassword("Change password") { newPasswordDialog(force = false) } }
        if (!Vault.decoy) {
            opts += (if (finger) "☝️  Turn fingerprint off" else "☝️  Turn fingerprint on") to {
                if (finger) confirmPassword("Turn fingerprint off") {
                    Vault.setFinger(this, "")
                    toast("Fingerprint off. Only your password opens the vault now — make sure it's a long one.")
                } else VaultFinger.enable(this) { ok, msg -> toast(if (ok) "Fingerprint on" else msg?.takeIf { it.isNotBlank() } ?: "Fingerprint not turned on") }
            }
            opts += "📝  New recovery code" to { confirmPassword("New recovery code") { newCode() } }
            opts += (if (Vault.hasDecoy(this)) "🎭  Decoy vault: ON" else "🎭  Decoy vault: OFF") to { decoyMenu() }
            opts += (if (Vault.breakIn(this)) "📸  Break-in photo: ON" else "📸  Break-in photo: OFF") to { breakInMenu() }
            opts += (if (Vault.hidden(this)) "🙈  Hidden from Settings: ON" else "🙈  Hidden from Settings: OFF") to { hiddenMenu() }
            opts += (if (Vault.wipeOnFail(this)) "🧨  Erase after 10 wrong tries: ON" else "🧨  Erase after 10 wrong tries: OFF") to { wipeSetting() }
        }
        opts += (if (Vault.videoInBackup(this)) "🎬  Videos in backup: ON" else "🎬  Videos in backup: OFF") to {
            val on = !Vault.videoInBackup(this)
            Vault.setVideoInBackup(this, on)
            toast(if (on) "Videos will be in your backups. Backups get much bigger." else "Videos stay on this phone only and are left out of backups.")
        }
        opts += "❓  Help & safety" to { help() }
        if (!Vault.decoy) opts += "🗑️  Delete vault" to { confirmPassword("Delete vault") { deleteVault() } }
        MaterialAlertDialogBuilder(this)
            .setTitle("Secret vault")
            .setItems(opts.map { it.first }.toTypedArray()) { _, which -> opts[which].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun decoyMenu() {
        if (Vault.hasDecoy(this)) {
            MaterialAlertDialogBuilder(this).setTitle("Decoy vault")
                .setMessage("Typing the decoy password on the lock screen opens a second, harmless vault. Put a few ordinary items in it so it looks real.")
                .setPositiveButton("Change decoy password") { _, _ -> confirmPassword("Decoy vault") { setDecoy() } }
                .setNeutralButton("Remove decoy") { _, _ -> confirmPassword("Remove decoy") { Vault.removeDecoy(this); toast("Decoy vault removed") } }
                .setNegativeButton("Close", null).show()
        } else {
            MaterialAlertDialogBuilder(this).setTitle("Decoy vault")
                .setMessage("If someone forces you to open the vault, type a different \"decoy\" password. It opens a second vault with only harmless things in it. Your real vault stays hidden and nothing on screen shows there is another one.")
                .setPositiveButton("Set up") { _, _ -> confirmPassword("Decoy vault") { setDecoy() } }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun setDecoy() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        Ui.hint(box, "Must be different from your real password. At least 6 characters.")
        val a = VaultUi.secretField(box, "Decoy password")
        val b = VaultUi.secretField(box, "Type it again")
        MaterialAlertDialogBuilder(this).setTitle("Decoy password").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val x = VaultUi.chars(a)
                val y = VaultUi.chars(b)
                if (x.size < 6 || !x.contentEquals(y)) { toast(if (x.size < 6) "At least 6 characters" else "The two passwords don't match"); x.fill(' '); y.fill(' '); return@setPositiveButton }
                y.fill(' ')
                slow("Setting up the decoy…", {
                    if (Vault.checkPassword(this, x)) "same" else { Vault.createDecoy(this, x); "ok" }
                }) { r, err ->
                    x.fill(' ')
                    when {
                        err != null -> toast("Couldn't set it up: ${err.message}")
                        r == "same" -> toast("That's your real password. Pick a different one.")
                        else -> MaterialAlertDialogBuilder(this).setTitle("Decoy ready")
                            .setMessage("Lock the vault, then type the decoy password to open the decoy and add a few ordinary things (e.g. a Netflix password, a random photo).\n\nThe fingerprint step still comes first, as usual.")
                            .setPositiveButton("OK", null).show()
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun breakInMenu() {
        if (Vault.breakIn(this)) {
            Vault.setBreakIn(this, false)
            toast("Break-in photo is OFF")
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("Break-in photo")
            .setMessage("After 3 wrong passwords in a row, Memo Rec quietly takes a photo with the front camera. You'll see it the next time you open the vault.\n\nPhotos are locked with this phone's security chip. Some phones play a shutter sound.")
            .setPositiveButton("Turn on") { _, _ ->
                if (IntruderCam.allowed(this)) { Vault.setBreakIn(this, true); toast("Break-in photo is ON") }
                else camPerm.launch(android.Manifest.permission.CAMERA)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun hiddenMenu() {
        if (Vault.hidden(this)) {
            Vault.setHidden(this, false)
            toast("The Secret vault button is back in Settings")
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("Hide the vault?")
            .setMessage("The Secret vault button disappears from Settings.\n\nTo open the vault: go to Settings and long-press the word \"Settings\" at the top of the screen.\n\nRemember this — there's no other hint.")
            .setPositiveButton("Hide it") { _, _ -> Vault.setHidden(this, true); toast("Hidden. Long-press \"Settings\" at the top to open it.") }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showIntruders() {
        val photos = IntruderCam.photos(this)
        if (photos.isEmpty()) { IntruderCam.clear(this); return }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val df = java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.ENGLISH)
        for ((t, b) in photos) {
            Ui.hint(box, df.format(java.util.Date(t))).setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4))
            val iv = ImageView(this)
            iv.adjustViewBounds = true
            iv.setImageBitmap(b)
            box.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val sv = android.widget.ScrollView(this)
        sv.addView(box)
        MaterialAlertDialogBuilder(this)
            .setTitle("⚠️ Someone tried to open your vault")
            .setView(sv)
            .setPositiveButton("Delete photos") { _, _ -> IntruderCam.clear(this) }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun confirmPassword(title: String, then: () -> Unit) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val f = VaultUi.secretField(box, "Current password")
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Continue") { _, _ ->
                val chars = VaultUi.chars(f)
                slow("Checking…", { Vault.checkPassword(this, chars) }) { ok, _ ->
                    chars.fill(' ')
                    if (ok == true) then() else toast("Wrong password")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun newCode() {
        val code = VaultCrypto.newRecoveryCode()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 20)
        box.setPadding(p, 0, p, 0)
        val t = Ui.text(box, code.split('-').take(3).joinToString("  ") + "\n" + code.split('-').drop(3).joinToString("  "), 19f, bold = true)
        t.typeface = Typeface.MONOSPACE
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10))
        Ui.hint(box, "Write this new code on paper. Your old code stops working when you save. Backups made before today still open with the OLD code.")
        val cb = CheckBox(this)
        cb.text = "I've written it down"
        cb.setTextColor(c(R.attr.mrText))
        box.addView(cb, Ui.lp(this, 6))
        val d = MaterialAlertDialogBuilder(this)
            .setTitle("New recovery code")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .show()
        val save = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        save.isEnabled = false
        cb.setOnCheckedChangeListener { _, on -> save.isEnabled = on }
        save.setOnClickListener {
            d.dismiss()
            slow("Saving…", { Vault.changeCode(this, code) }) { _, err ->
                toast(if (err == null) "New recovery code saved. Make a new backup so it uses this code too." else "Couldn't save: ${err.message}")
            }
        }
    }

    private fun wipeSetting() {
        val on = Vault.wipeOnFail(this)
        if (on) {
            Vault.setWipeOnFail(this, false)
            toast("Erase after 10 wrong tries is OFF")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Erase after 10 wrong tries?")
            .setMessage("If someone types a wrong password 10 times, everything in the vault is erased from this phone. Only turn this on if you keep a backup and your recovery code is on paper.")
            .setPositiveButton("Turn on") { _, _ -> Vault.setWipeOnFail(this, true); toast("Erase after 10 wrong tries is ON") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun help() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Help & safety")
            .setMessage(
                "Why are screenshots black?\nScreenshots, screen recording and screen sharing are blocked on every vault screen, so other apps can't see your secrets.\n\n" +
                    "How is it protected?\nAES-256 encryption. Your password (and fingerprint) unlock it, plus a recovery code on paper.\n\n" +
                    "New phone?\nBack up from Settings → Backup. On the new phone, restore the backup, open the vault with your password or recovery code, then turn fingerprint on again.\n\n" +
                    "Copying\nPasswords can be copied; the clipboard is cleared after 30 seconds. Seed phrases can never be copied.\n\n" +
                    "Lost password AND recovery code?\nThe vault can't be opened by anyone."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun deleteVault() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete the whole vault?")
            .setMessage("Everything in the secret vault will be erased from this phone. This can't be undone.")
            .setPositiveButton("Delete") { _, _ ->
                Vault.wipe(this)
                toast("Secret vault deleted")
                showIntro()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
