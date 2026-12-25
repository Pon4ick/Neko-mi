package org.nekomanga.mi.health

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.nekomanga.constants.MdConstants
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.mi.sources.SourceLoader
import org.nekomanga.presentation.screens.browse.CatalogRuntime
import org.nekomanga.presentation.screens.browse.activeCatalogs
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private fun HttpSource.catalogRequestOrNull(): Request? =
    try {
        catalogHealthRequest().takeIf { it.method == "GET" || it.method == "HEAD" }
    } catch (e: CancellationException) {
        throw e
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: NotImplementedError) {
        null
    } catch (_: LinkageError) {
        null
    }

internal fun catalogProbe(key: String, source: Source) =
    Probe(key, (source.javaClass.classLoader as? SourceLoader)?.identity) { traffic ->
        if (source !is HttpSource) throw UnsupportedOperationException()
        val catalog = source.catalogRequestOrNull()
        if (catalog != null) {
            traffic.measure(source.client, catalog, ProbeTarget.CATALOG)
        } else {
            val home =
                source.getHomeUrl().toHttpUrlOrNull()?.takeIf {
                    it.username.isEmpty() &&
                        it.password.isEmpty() &&
                        it != MdConstants.baseUrl.toHttpUrlOrNull()
                } ?: throw UnsupportedOperationException()
            val request = Request.Builder().url(home).headers(source.headers).build()
            traffic.measure(source.client, request, ProbeTarget.WEBSITE)
        }
    }

internal val dexProbe =
    Probe(MdConstants.name) { traffic ->
        val request =
            Request.Builder()
                .url(MdConstants.Api.baseUrl + MdConstants.Api.manga + "?limit=1")
                .build()
        traffic.measure(Injekt.get<NetworkHelper>().mangadexClient, request, ProbeTarget.CATALOG)
    }

internal fun decodeReadings(raw: String): Map<String, Reading> =
    try {
        Json.decodeFromString(raw)
    } catch (_: SerializationException) {
        emptyMap()
    }

internal fun Context.networkStatus(): NetworkCapabilities? {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return null
    return manager.getNetworkCapabilities(manager.activeNetwork)?.takeIf {
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

internal object SourceHealth {
    private var instance: HealthMonitor? = null

    @Synchronized
    fun monitor(context: Context): HealthMonitor {
        instance?.let {
            return it
        }
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("extension_sources", Context.MODE_PRIVATE)
        val options = SourceOptions(app)
        val trust = ExtensionTrust(app)
        return HealthMonitor(
                decodeReadings(prefs.getString("health_v1", null) ?: "{}"),
                { readings ->
                    prefs.edit { putString("health_v1", Json.encodeToString(readings)) }
                },
                { app.networkStatus() != null },
                { probe ->
                    probe.key == MdConstants.name ||
                        probe.key !in options.disabled && probe.entry?.let(trust::allows) == true
                },
                { CatalogRuntime.permits },
                { CatalogRuntime.deadline().remainingMillis() },
            )
            .also { instance = it }
    }
}

internal class HealthWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val options = MiOptions()
            if (options.healthHours.get() !in intervals) return@withContext Result.success()
            val network = applicationContext.networkStatus() ?: return@withContext Result.success()
            if (
                options.healthWifi.get() &&
                    !network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            )
                return@withContext Result.success()
            try {
                val sources = applicationContext.activeCatalogs(emptyList())
                SourceHealth.monitor(applicationContext)
                    .bulk(listOf(dexProbe) + sources.map { catalogProbe(it.key, it.source) })
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Result.failure()
            }
        }

    companion object {
        private const val NAME = "mi_source_health"
        val intervals = listOf(6, 12, 24, 72, 168)

        fun schedule(context: Context) {
            val options = MiOptions()
            val work = WorkManager.getInstance(context)
            val hours = options.healthHours.get()
            if (hours !in intervals) {
                work.cancelUniqueWork(NAME)
                return
            }
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .setRequiresCharging(options.healthCharging.get())
                    .build()
            val request =
                PeriodicWorkRequestBuilder<HealthWorker>(hours.toLong(), TimeUnit.HOURS)
                    .setInitialDelay(hours.toLong(), TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
