package com.basira.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

object LocationHelper {
    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Calls back on the main thread with a recent location, or null if none could be found. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun getLocation(ctx: Context, callback: (Location?) -> Unit) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val enabled = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try {
                lm.isProviderEnabled(it)
            } catch (e: Exception) {
                false
            }
        }
        var best: Location? = null
        for (p in enabled) {
            try {
                val l = lm.getLastKnownLocation(p)
                val cur = best
                if (l != null && (cur == null || l.time > cur.time)) best = l
            } catch (e: SecurityException) {
                // provider not permitted (approximate location only): try the next one
            }
        }
        val last = best
        if (last != null && System.currentTimeMillis() - last.time < 60_000) {
            callback(last)
            return
        }
        val provider = enabled.firstOrNull()
        if (provider == null) {
            callback(last)
            return
        }
        val done = AtomicBoolean(false)
        val finish: (Location?) -> Unit = { l -> if (done.compareAndSet(false, true)) callback(l) }
        Handler(Looper.getMainLooper()).postDelayed({ finish(last) }, 15000)
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, ContextCompat.getMainExecutor(ctx)) { l ->
                    finish(l ?: last)
                }
            } else {
                lm.requestSingleUpdate(provider, object : LocationListener {
                    override fun onLocationChanged(location: Location) { finish(location) }
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }, Looper.getMainLooper())
            }
        } catch (e: SecurityException) {
            finish(last)
        }
    }
}
