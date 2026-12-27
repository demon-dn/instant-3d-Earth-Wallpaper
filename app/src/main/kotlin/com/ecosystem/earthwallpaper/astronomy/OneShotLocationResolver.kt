package com.ecosystem.earthwallpaper.astronomy

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.ecosystem.earthwallpaper.model.ObserverGeoCoord
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.round
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Strictly one-shot coarse location resolver (`ACCESS_COARSE_LOCATION` only).
 *
 * Queries FusedLocationProviderClient (`PRIORITY_BALANCED_POWER_ACCURACY`) once with a 6s timeout
 * and falls back to Android [LocationManager] (`FUSED_PROVIDER` / `NETWORK_PROVIDER` / cached
 * `getLastKnownLocation`). Coordinates are quantized to `0.05°` coarse precision with zero
 * continuous location listeners or background GPS.
 */
object OneShotLocationResolver {

    private const val TIMEOUT_MS = 6_000L
    private const val COARSE_PRECISION_STEPS_PER_DEG = 20.0 // 1 / 0.05°

    suspend fun resolveCoarseOnce(context: Context): Result<ObserverGeoCoord> {
        val appContext = context.applicationContext
        val permissionState = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (permissionState != PackageManager.PERMISSION_GRANTED) {
            return Result.failure(SecurityException("ACCESS_COARSE_LOCATION permission not granted"))
        }

        val resolved: Location? = withTimeoutOrNull(TIMEOUT_MS) {
            queryFusedOnce(appContext) ?: queryLocationManagerFallback(appContext)
        }

        return if (resolved != null && resolved.latitude.isFinite() && resolved.longitude.isFinite()) {
            Result.success(toCoarseObserverCoord(resolved.latitude, resolved.longitude))
        } else {
            Result.failure(IllegalStateException("Coarse location unavailable"))
        }
    }

    internal fun toCoarseObserverCoord(latDeg: Double, lonDeg: Double): ObserverGeoCoord {
        val roundedLat = (round(latDeg * COARSE_PRECISION_STEPS_PER_DEG) / COARSE_PRECISION_STEPS_PER_DEG)
            .toFloat()
            .coerceIn(WallpaperConfig.MIN_LATITUDE_DEG, WallpaperConfig.MAX_LATITUDE_DEG)
        val roundedLon = (round(lonDeg * COARSE_PRECISION_STEPS_PER_DEG) / COARSE_PRECISION_STEPS_PER_DEG)
            .toFloat()
            .coerceIn(WallpaperConfig.MIN_LONGITUDE_DEG, WallpaperConfig.MAX_LONGITUDE_DEG)
        return ObserverGeoCoord(
            latDeg = roundedLat,
            lonDeg = roundedLon,
            isCustom = true,
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun queryFusedOnce(appContext: Context): Location? {
        if (!hasCoarsePermission(appContext)) return null
        return runCatching {
            val client = LocationServices.getFusedLocationProviderClient(appContext)
            suspendCancellableCoroutine<Location?> { cont ->
                val resumed = AtomicBoolean(false)
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }

                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                    .addOnSuccessListener { location ->
                        if (location != null) {
                            if (resumed.compareAndSet(false, true)) {
                                cont.resume(location)
                            }
                        } else {
                            client.lastLocation
                                .addOnSuccessListener { cached ->
                                    if (resumed.compareAndSet(false, true)) {
                                        cont.resume(cached)
                                    }
                                }
                                .addOnFailureListener {
                                    if (resumed.compareAndSet(false, true)) {
                                        cont.resume(null)
                                    }
                                }
                        }
                    }
                    .addOnFailureListener {
                        client.lastLocation
                            .addOnSuccessListener { cached ->
                                if (resumed.compareAndSet(false, true)) {
                                    cont.resume(cached)
                                }
                            }
                            .addOnFailureListener {
                                if (resumed.compareAndSet(false, true)) {
                                    cont.resume(null)
                                }
                            }
                    }
                    .addOnCanceledListener {
                        if (resumed.compareAndSet(false, true)) {
                            cont.resume(null)
                        }
                    }
            }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private suspend fun queryLocationManagerFallback(appContext: Context): Location? =
        withContext(Dispatchers.Main.immediate) {
            if (!hasCoarsePermission(appContext)) return@withContext null
            val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return@withContext null

            val candidateProviders = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(LocationManager.FUSED_PROVIDER)
                }
                add(LocationManager.NETWORK_PROVIDER)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                for (provider in candidateProviders) {
                    val enabled = runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
                    if (!enabled) continue
                    val current = runCatching {
                        suspendCancellableCoroutine<Location?> { cont ->
                            val resumed = AtomicBoolean(false)
                            val signal = CancellationSignal()
                            cont.invokeOnCancellation { signal.cancel() }
                            manager.getCurrentLocation(
                                provider,
                                signal,
                                appContext.mainExecutor,
                            ) { location ->
                                if (resumed.compareAndSet(false, true)) {
                                    cont.resume(location)
                                }
                            }
                        }
                    }.getOrNull()
                    if (current != null) return@withContext current
                }
            }

            val lastKnownProviders = buildList {
                addAll(candidateProviders)
                add(LocationManager.PASSIVE_PROVIDER)
            }
            var bestCached: Location? = null
            for (provider in lastKnownProviders) {
                val loc = runCatching { manager.getLastKnownLocation(provider) }.getOrNull() ?: continue
                if (bestCached == null || loc.time > bestCached.time) {
                    bestCached = loc
                }
            }
            bestCached
        }

    private fun hasCoarsePermission(appContext: Context): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
}
