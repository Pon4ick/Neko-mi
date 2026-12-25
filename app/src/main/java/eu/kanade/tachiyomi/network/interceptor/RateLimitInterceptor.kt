package eu.kanade.tachiyomi.network.interceptor

import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import okhttp3.OkHttpClient
import org.nekomanga.core.network.interceptor.rateLimit as nekoLimit

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
) = nekoLimit(permits, period, unit)

fun OkHttpClient.Builder.rateLimit(permits: Int, period: Duration = 1.seconds) =
    nekoLimit(permits, period.inWholeMilliseconds, TimeUnit.MILLISECONDS)
