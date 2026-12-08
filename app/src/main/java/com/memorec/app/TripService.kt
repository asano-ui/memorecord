package com.memorec.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/** Mileage log: counts km from GPS while a trip is running, then saves a TRIP memo. */
class TripService : Service() {

    companion object {
        @Volatile var running = false
        @Volatile var km = 0.0
        @Volatile var startedAt = 0L
        const val ACTION_START = "com.memorec.app.TRIP_START"
        const val ACTION_STOP = "com.memorec.app.TRIP_STOP"
        private const val CHANNEL = "trip"
        private const val NOTIF_ID = 8

        fun start(c: Context) {
            if (!LocationHelper.hasPermission(c)) {
                Toast.makeText(c, "Allow location for Memo Rec to log trips", Toast.LENGTH_LONG).show()
                return
            }
            ContextCompat.startForegroundService(c, Intent(c, TripService::class.java).setAction(ACTION_START))
        }

        fun stop(c: Context) {
            c.startService(Intent(c, TripService::class.java).setAction(ACTION_STOP))
        }

        fun status(): String =
            if (!running) "Trip log: not running"
            else String.format(
                Locale.US, "Trip: %.1f km · %s", km,
                ShareUtil.formatDuration(SystemClock.elapsedRealtime() - startedAt)
            )
    }

    private var lm: LocationManager? = null
    private var last: Location? = null
    private var lastNotify = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!running) begin()
            ACTION_STOP -> finishTrip()
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            ServiceCompat.startForeground(this, NOTIF_ID, notification(), type)
        } catch (e: Exception) {
            stopSelf()
            return
        }
        running = true
        km = 0.0
        last = null
        startedAt = SystemClock.elapsedRealtime()
        lm = getSystemService(LocationManager::class.java)
        try {
            lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 5f, listener, Looper.getMainLooper())
        } catch (e: Exception) {
            Toast.makeText(this, "GPS not available", Toast.LENGTH_LONG).show()
        }
        Toast.makeText(this, "Trip started", Toast.LENGTH_SHORT).show()
    }

    private fun onFix(l: Location) {
        if (l.hasAccuracy() && l.accuracy > 35f) return
        val p = last
        if (p == null) {
            last = l
        } else {
            val d = p.distanceTo(l)
            val secs = (l.time - p.time) / 1000.0
            // ignore GPS jitter (< 8 m) and impossible jumps (> 250 km/h)
            if (d >= 8f && (secs <= 0 || d / secs < 70)) {
                km += d / 1000.0
                last = l
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotify > 5000) {
            lastNotify = now
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification())
        }
    }

    private fun notification(): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Trip log", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 3, Intent(this, TripService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_route)
            .setContentTitle("Trip running")
            .setContentText(String.format(Locale.US, "%.1f km so far", km))
            .setContentIntent(open)
            .addAction(0, "Stop & save", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun finishTrip() {
        if (running) {
            running = false
            try {
                lm?.removeUpdates(listener)
            } catch (e: Exception) {
            }
            val dur = SystemClock.elapsedRealtime() - startedAt
            val end = last
            MemoDb(this).insert(
                Memo(
                    type = MemoType.TRIP,
                    text = String.format(Locale.US, "Trip %.1f km in %s", km, ShareUtil.formatDuration(dur)),
                    durationMs = dur,
                    distanceKm = km,
                    lat = end?.latitude,
                    lng = end?.longitude
                )
            )
            Toast.makeText(this, String.format(Locale.US, "Trip saved: %.1f km", km), Toast.LENGTH_LONG).show()
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running) {
            // keep what we have if Android stops the service
            running = false
            try {
                lm?.removeUpdates(listener)
            } catch (e: Exception) {
            }
        }
        super.onDestroy()
    }
}
