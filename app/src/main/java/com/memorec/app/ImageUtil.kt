package com.memorec.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Location
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ImageUtil {

    /** Loads a small, correctly rotated version of a photo. */
    fun loadThumb(path: String, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) {
            sample *= 2
        }
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null

        val rotation = try {
            when (ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
        if (rotation == 0f) return bmp
        val m = Matrix().apply { postRotate(rotation) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    fun videoThumb(path: String): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            r.getFrameAtTime(500_000)
        } catch (e: Exception) {
            null
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    fun mediaDuration(path: String): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    /** Burns date, time and location into the bottom of the photo (proof shot). */
    fun stamp(path: String, location: Location?): Boolean {
        val src = loadThumb(path, 2000) ?: return false
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val textSize = (w.coerceAtMost(h) * 0.035f).coerceAtLeast(18f)

        val line1 = SimpleDateFormat("EEE, d MMM yyyy  h:mm:ss a", Locale.ENGLISH).format(Date())
        val line2 = if (location != null) {
            String.format(Locale.US, "GPS %.6f, %.6f  (±%.0fm)", location.latitude, location.longitude, location.accuracy)
        } else "GPS unavailable"
        val line3 = "MEMO//REC"

        val pad = textSize * 0.7f
        val boxH = textSize * 3 * 1.3f + pad * 2
        val bg = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        c.drawRect(0f, h - boxH, w, h, bg)

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(3f, 0f, 0f, Color.BLACK)
        }
        val accent = Paint(p).apply { color = Color.rgb(0, 229, 255) }
        var y = h - boxH + pad + textSize
        c.drawText(line1, pad, y, p)
        y += textSize * 1.3f
        c.drawText(line2, pad, y, p)
        y += textSize * 1.3f
        c.drawText(line3, pad, y, accent)

        return try {
            FileOutputStream(File(path)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            true
        } catch (e: Exception) {
            false
        }
    }
}
