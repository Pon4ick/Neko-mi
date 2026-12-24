package org.nekomanga.mi.health

import eu.kanade.tachiyomi.network.await
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.serialization.Serializable
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

@Serializable
internal enum class ProbeTarget {
    CATALOG,
    WEBSITE,
}

// One listener per probe. Redirects replace the intermediate header time with the final one.
internal class ProbeTraffic(private val clock: TimeSource) : EventListener() {
    private lateinit var start: TimeMark
    var target: ProbeTarget? = null
        private set

    @Volatile
    var ms: Long? = null
        private set

    @Volatile
    var code: Int? = null
        private set

    @Volatile
    var retry = 0L
        private set

    override fun callStart(call: Call) {
        start = clock.markNow()
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        ms = start.elapsedNow().inWholeMilliseconds
        code = response.code
        retry = 0L
        if (response.code == 429 || response.code == 503) {
            val header = response.header("Retry-After") ?: return
            retry =
                header.toLongOrNull()?.let {
                    System.currentTimeMillis() + it.coerceIn(0, Int.MAX_VALUE.toLong()) * 1000
                }
                    ?: runCatching {
                        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US)
                            .parse(header)
                            ?.time
                    }
                        .getOrNull()
                    ?: 0L
        }
    }

    suspend fun measure(client: OkHttpClient, request: Request, endpoint: ProbeTarget) {
        target = endpoint
        val fresh =
            request
                .newBuilder()
                .cacheControl(CacheControl.FORCE_NETWORK)
                .removeHeader("If-None-Match")
                .removeHeader("If-Modified-Since")
                .build()
        val probeClient =
            client
                .newBuilder()
                .cache(null)
                .eventListener(this)
                .addNetworkInterceptor { chain ->
                    // Stop challenges before an outer interceptor can open a WebView.
                    val response = chain.proceed(chain.request())
                    if (response.header("cf-mitigated") == "challenge") {
                        response.close()
                        throw Challenge()
                    }
                    response
                }
                .build()
        probeClient.newCall(fresh).await().use { response ->
            if (response.networkResponse == null || code == null || code == 304)
                throw NoMeasurement()
            if (!response.isSuccessful || code !in 200..299) throw IOException("HTTP $code")
        }
    }
}
