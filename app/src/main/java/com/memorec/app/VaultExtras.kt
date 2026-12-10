package com.memorec.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import java.io.File
import java.security.MessageDigest

/**
 * Break-in alert: after 3 wrong tries a front-camera photo is taken quietly.
 * Photos are locked with this phone's security chip and shown after the next correct unlock.
 */
object IntruderCam {
    private fun dir(c: Context) = File(c.filesDir, "intruders")

    fun allowed(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun capture(ctx: Context) {
        val c = ctx.applicationContext
        if (!allowed(c)) return
        try {
            val cm = c.getSystemService(CameraManager::class.java) ?: return
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            } ?: return
            val ch = cm.getCameraCharacteristics(id)
            val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG) ?: return
            val size = sizes.filter { it.width >= 480 }.minByOrNull { it.width * it.height } ?: sizes.first()
            val thread = HandlerThread("intruder").apply { start() }
            val h = Handler(thread.looper)
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
            var device: CameraDevice? = null
            var frames = 0
            var finished = false
            fun finish() {
                if (finished) return
                finished = true
                try { device?.close() } catch (e: Exception) {}
                try { reader.close() } catch (e: Exception) {}
                thread.quitSafely()
            }
            reader.setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return@setOnImageAvailableListener
                frames++
                if (finished || frames < 5) { img.close(); return@setOnImageAvailableListener } // let exposure settle
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                img.close()
                save(c, bytes)
                finish()
            }, h)
            h.postDelayed({ finish() }, 6000)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    try {
                        cam.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                try {
                                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    req.addTarget(reader.surface)
                                    req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                    req.set(CaptureRequest.JPEG_ORIENTATION, ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270)
                                    s.setRepeatingRequest(req.build(), null, h)
                                } catch (e: Exception) { finish() }
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) = finish()
                        }, h)
                    } catch (e: Exception) { finish() }
                }

                override fun onDisconnected(cam: CameraDevice) = finish()
                override fun onError(cam: CameraDevice, error: Int) = finish()
            }, h)
        } catch (e: Exception) {
        }
    }

    private fun save(c: Context, jpeg: ByteArray) {
        try {
            val d = dir(c).apply { mkdirs() }
            File(d, "${System.currentTimeMillis()}.bin").writeBytes(VaultCrypto.deviceSeal(jpeg))
            d.listFiles()?.sortedByDescending { it.name }?.drop(20)?.forEach { it.delete() }
        } catch (e: Exception) {
        }
    }

    fun count(c: Context) = dir(c).listFiles()?.size ?: 0

    /** (time, photo) newest first. */
    fun photos(c: Context): List<Pair<Long, Bitmap>> = (dir(c).listFiles() ?: emptyArray()).sortedByDescending { it.name }.mapNotNull { f ->
        try {
            val bytes = VaultCrypto.deviceOpen(f.readBytes())
            val o = BitmapFactory.Options().apply { inSampleSize = 2 }
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return@mapNotNull null
            (f.name.substringBefore('.').toLongOrNull() ?: 0L) to b
        } catch (e: Exception) {
            null
        }
    }

    fun clear(c: Context) {
        dir(c).deleteRecursively()
    }
}

/** BIP39 seed phrase check: every word on the official 2,048-word list, and the built-in checksum. */
object Bip39 {
    private const val RES = "org/bitcoinj/crypto/mnemonic/wordlist/english.txt"
    private var cached: List<String>? = null

    fun words(): List<String>? {
        cached?.let { return it }
        return try {
            val s = Bip39::class.java.classLoader?.getResourceAsStream(RES) ?: return null
            val l = s.bufferedReader().use { r -> r.readLines() }.map { it.trim() }.filter { it.isNotEmpty() }
            if (l.size != 2048) null else l.also { cached = it }
        } catch (e: Exception) {
            null
        }
    }

    data class Report(val unknown: List<Pair<Int, String>>, val suggestions: Map<Int, List<String>>, val checksumOk: Boolean?)

    /** null = word list not available. */
    fun check(input: List<String>): Report? {
        val list = words() ?: return null
        val index = HashMap<String, Int>(4096)
        list.forEachIndexed { i, w -> index[w] = i }
        val unknown = input.withIndex().filter { it.value !in index }.map { it.index to it.value }
        val sugg = unknown.associate { (i, w) -> i to suggest(list, w) }
        val n = input.size
        val checksum = if (unknown.isEmpty() && n in 12..24 && n % 3 == 0) {
            val bits = BooleanArray(n * 11)
            input.forEachIndexed { i, w ->
                val v = index[w]!!
                for (b in 0 until 11) bits[i * 11 + b] = (v shr (10 - b)) and 1 == 1
            }
            val ent = n * 11 * 32 / 33
            val entropy = ByteArray(ent / 8)
            for (i in 0 until ent) if (bits[i]) entropy[i / 8] = (entropy[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
            val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
            entropy.fill(0)
            var ok = true
            for (i in 0 until n * 11 - ent) {
                val hb = (hash[i / 8].toInt() shr (7 - i % 8)) and 1 == 1
                if (hb != bits[ent + i]) ok = false
            }
            bits.fill(false)
            ok
        } else null
        return Report(unknown, sugg, checksum)
    }

    /** Closest real words (same first 4 letters, or 1–2 typos). */
    private fun suggest(list: List<String>, w: String): List<String> {
        if (w.length >= 4) list.firstOrNull { it.startsWith(w.take(4)) }?.let { return listOf(it) }
        return list.map { it to dist(it, w) }.filter { it.second <= 2 }.sortedBy { it.second }.take(3).map { it.first }
    }

    private fun dist(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }
}

/** Password health: weak and reused passwords. */
object PwHealth {
    private val COMMON = setOf("123456", "12345678", "123456789", "password", "qwerty", "abc123", "111111", "000000", "iloveyou", "password1", "1234", "12345")

    fun weak(item: VaultItem): Boolean {
        val p = item.str("pass")
        if (p.isEmpty()) return false
        if (p.length < 10) return true
        if (p.lowercase() in COMMON) return true
        if (p.all { it.isDigit() } || p.all { it.isLetter() }) return true
        val u = item.str("user").lowercase()
        if (u.isNotEmpty() && p.lowercase().contains(u.substringBefore('@'))) return true
        return false
    }

    fun reused(all: List<VaultItem>): Set<String> {
        val groups = all.filter { it.kind == "password" && it.str("pass").isNotEmpty() }.groupBy { it.str("pass") }
        return groups.values.filter { it.size > 1 }.flatten().map { it.id }.toSet()
    }
}
