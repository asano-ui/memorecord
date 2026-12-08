package com.memorec.app

import android.content.Context
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File

object OcrUtil {

    /** Reads text from a photo (works offline) and returns it with the RM total it found. */
    fun scan(ctx: Context, path: String, done: (text: String?, amount: Double?) -> Unit) {
        val image = try {
            InputImage.fromFilePath(ctx, AppFiles.uri(ctx, File(path)))
        } catch (e: Exception) {
            done(null, null); return
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val text = result.text
                done(text, findTotal(text))
                recognizer.close()
            }
            .addOnFailureListener {
                done(null, null)
                recognizer.close()
            }
    }

    private val number = Regex("""(?<![\d.])(\d{1,6}(?:,\d{3})*[.,]\d{2})(?!\d)""")
    private val rmNumber = Regex("""RM\s?(\d{1,6}(?:,\d{3})*[.,]\d{2})""", RegexOption.IGNORE_CASE)
    private val totalWords = Regex("""(grand\s*total|total|jumlah|amount|net|payable|bayar)""", RegexOption.IGNORE_CASE)

    private fun toDouble(s: String): Double? {
        val clean = if (s.length > 3 && s[s.length - 3] == ',') {
            s.substring(0, s.length - 3).replace(",", "").replace(".", "") + "." + s.takeLast(2)
        } else s.replace(",", "")
        return clean.toDoubleOrNull()
    }

    /** Picks the most likely total: numbers on TOTAL/JUMLAH lines first, then RM amounts, then any amount. */
    fun findTotal(text: String): Double? {
        val lines = text.lines()
        val onTotalLines = mutableListOf<Double>()
        for ((i, line) in lines.withIndex()) {
            if (totalWords.containsMatchIn(line) && !line.contains("sub", ignoreCase = true)) {
                val here = number.findAll(line).mapNotNull { toDouble(it.groupValues[1]) }.toList()
                if (here.isNotEmpty()) onTotalLines += here
                else lines.getOrNull(i + 1)?.let { next ->
                    onTotalLines += number.findAll(next).mapNotNull { toDouble(it.groupValues[1]) }
                }
            }
        }
        if (onTotalLines.isNotEmpty()) return onTotalLines.max()

        val rm = rmNumber.findAll(text).mapNotNull { toDouble(it.groupValues[1]) }.toList()
        if (rm.isNotEmpty()) return rm.max()

        return number.findAll(text).mapNotNull { toDouble(it.groupValues[1]) }
            .filter { it < 100_000 }.maxOrNull()
    }
}
