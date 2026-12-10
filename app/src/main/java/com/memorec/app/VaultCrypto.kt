package com.memorec.app

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Secret vault cryptography.
 *
 *  - Everything is encrypted with one random 256-bit master key (AES-256-GCM).
 *  - The master key is stored only "wrapped" (encrypted):
 *      · by a key made from the password (PBKDF2-HMAC-SHA256, many rounds)
 *      · by a key made from the recovery code written on paper
 *  - On this phone the password copy is wrapped again by a key inside the
 *    phone's security chip (Android Keystore), so a copied file can't be
 *    guessed offline.
 *  - Big files (videos) are encrypted in 64 KB chunks so RAM stays low;
 *    every chunk is authenticated and the last one is marked, so a cut or
 *    edited file is detected.
 */
object VaultCrypto {
    const val PW_ROUNDS = 310_000
    const val RC_ROUNDS = 100_000
    private const val CHUNK = 64 * 1024
    private val MAGIC = byteArrayOf('M'.code.toByte(), 'R'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val DEV_KEY = "memorec_vault_device"
    private const val BIO_KEY = "memorec_vault_finger"

    private val rnd = SecureRandom()

    fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    /** Password / recovery code -> 256-bit key. */
    fun derive(secret: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(secret, salt, rounds, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    // ---------- small blobs: iv(12) + ciphertext+tag ----------

    fun seal(key: ByteArray, plain: ByteArray, label: String): ByteArray {
        val iv = random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(label.toByteArray())
        return iv + c.doFinal(plain)
    }

    /** Throws if the key is wrong or the data was changed. */
    fun open(key: ByteArray, blob: ByteArray, label: String): ByteArray {
        if (blob.size < 28) throw IOException("Damaged data")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob, 0, 12))
        c.updateAAD(label.toByteArray())
        return c.doFinal(blob, 12, blob.size - 12)
    }

    // ---------- streams (any size) ----------

    private fun nonce(base: ByteArray, counter: Long): ByteArray {
        val n = base.copyOf()
        for (i in 0 until 8) n[4 + i] = (n[4 + i].toInt() xor (counter ushr (56 - 8 * i)).toInt()).toByte()
        return n
    }

    private fun aad(counter: Long, last: Boolean): ByteArray {
        val a = ByteArray(9)
        for (i in 0 until 8) a[i] = (counter ushr (56 - 8 * i)).toByte()
        a[8] = if (last) 1 else 0
        return a
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** Encrypts [input] into [output]. [onProgress] gets plain bytes done; throw from it to cancel. */
    fun encryptStream(key: ByteArray, input: InputStream, output: OutputStream, onProgress: (Long) -> Unit = {}) {
        val out = DataOutputStream(output)
        val base = random(12)
        out.write(MAGIC)
        out.write(base)
        val sk = SecretKeySpec(key, "AES")
        var buf = ByteArray(CHUNK)
        var next = ByteArray(CHUNK)
        var n = readFully(input, buf)
        var counter = 0L
        var total = 0L
        while (true) {
            val m = if (n == CHUNK) readFully(input, next) else 0
            val last = n < CHUNK || m == 0
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, sk, GCMParameterSpec(128, nonce(base, counter)))
            c.updateAAD(aad(counter, last))
            val ct = c.doFinal(buf, 0, n)
            out.writeByte(if (last) 1 else 0)
            out.writeInt(ct.size)
            out.write(ct)
            total += n
            onProgress(total)
            if (last) break
            val t = buf; buf = next; next = t
            n = m
            counter++
        }
        out.flush()
    }

    fun decryptStream(key: ByteArray, input: InputStream, output: OutputStream, onProgress: (Long) -> Unit = {}) {
        val din = DataInputStream(BufferedInputStream(input, CHUNK + 32))
        val magic = ByteArray(4)
        din.readFully(magic)
        if (!magic.contentEquals(MAGIC)) throw IOException("Not a vault file")
        val base = ByteArray(12)
        din.readFully(base)
        val sk = SecretKeySpec(key, "AES")
        var counter = 0L
        var total = 0L
        while (true) {
            val flag = din.read()
            if (flag < 0) throw IOException("File is cut short")
            val len = din.readInt()
            if (len < 16 || len > CHUNK + 16) throw IOException("Damaged file")
            val ct = ByteArray(len)
            din.readFully(ct)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, sk, GCMParameterSpec(128, nonce(base, counter)))
            c.updateAAD(aad(counter, flag == 1))
            val plain = c.doFinal(ct)
            output.write(plain)
            total += plain.size
            onProgress(total)
            if (flag == 1) break
            counter++
        }
        output.flush()
    }

    // ---------- Android Keystore (security chip) ----------

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun deviceKey(): SecretKey {
        (keyStore().getKey(DEV_KEY, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(DEV_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    /** Wraps with the phone-bound key (can't be used on another phone). */
    fun deviceSeal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, deviceKey())
        return c.iv + c.doFinal(plain)
    }

    fun deviceOpen(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, deviceKey(), GCMParameterSpec(128, blob, 0, 12))
        return c.doFinal(blob, 12, blob.size - 12)
    }

    /** New fingerprint key. It stops working if fingerprints on the phone change. */
    fun newFingerKey() {
        val ks = keyStore()
        if (ks.containsAlias(BIO_KEY)) ks.deleteEntry(BIO_KEY)
        val b = KeyGenParameterSpec.Builder(BIO_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(b.build())
        g.generateKey()
    }

    /** Cipher that only works after a fingerprint. Throws KeyPermanentlyInvalidatedException if fingerprints changed. */
    fun fingerCipher(iv: ByteArray?): Cipher {
        val key = keyStore().getKey(BIO_KEY, null) as? SecretKey ?: throw IOException("No fingerprint key")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        if (iv == null) c.init(Cipher.ENCRYPT_MODE, key)
        else c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return c
    }

    fun deleteFingerKey() {
        try {
            val ks = keyStore()
            if (ks.containsAlias(BIO_KEY)) ks.deleteEntry(BIO_KEY)
        } catch (_: Exception) {
        }
    }

    // ---------- recovery code ----------

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O, 1/I

    /** 24 random characters = 120 bits, shown as 6 groups of 4. */
    fun newRecoveryCode(): String {
        val sb = StringBuilder()
        for (i in 0 until 24) {
            if (i > 0 && i % 4 == 0) sb.append('-')
            sb.append(ALPHABET[rnd.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    /** Ignores spaces, dashes and small letters. */
    fun normalizeCode(s: String): String = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
}
