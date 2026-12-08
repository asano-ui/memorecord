package com.memorec.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.Locale

object LocationHelper {

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Calls [cb] with the last known location right away (if any), then again with a fresh fix.
     * The caller keeps whichever is newest.
     */
    @SuppressLint("MissingPermission")
    fun fetch(ctx: Context, cb: (Location) -> Unit) {
        if (!hasPermission(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        val providers = try {
            lm.getProviders(true)
        } catch (e: Exception) {
            return
        }

        providers.mapNotNull {
            try {
                lm.getLastKnownLocation(it)
            } catch (e: Exception) {
                null
            }
        }.maxByOrNull { it.time }?.let(cb)

        val wanted = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { it in providers }
        for (prov in wanted) {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    lm.getCurrentLocation(prov, null, ctx.mainExecutor) { loc -> if (loc != null) cb(loc) }
                } else {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(prov, object : LocationListener {
                        override fun onLocationChanged(location: Location) = cb(location)
                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) {}
                    }, Looper.getMainLooper())
                }
            } catch (e: Exception) {
                // provider not usable right now
            }
        }
    }

    fun mapsUrl(lat: Double, lng: Double) =
        String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lng)

    fun openMaps(ctx: Context, lat: Double, lng: Double) {
        val uri = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", lat, lng, lat, lng))
        open(ctx, Intent(Intent.ACTION_VIEW, uri), mapsUrl(lat, lng))
    }

    fun openWaze(ctx: Context, lat: Double, lng: Double) {
        val uri = Uri.parse(String.format(Locale.US, "https://waze.com/ul?ll=%.6f,%.6f&navigate=yes", lat, lng))
        open(ctx, Intent(Intent.ACTION_VIEW, uri).setPackage("com.waze"), uri.toString())
    }

    private fun open(ctx: Context, i: Intent, fallbackUrl: String) {
        try {
            ctx.startActivity(i)
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
            } catch (e2: Exception) {
                Toast.makeText(ctx, "No maps app found", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
