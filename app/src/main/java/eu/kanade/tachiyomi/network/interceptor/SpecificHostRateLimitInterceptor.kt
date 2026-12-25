package eu.kanade.tachiyomi.network.interceptor

import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.nekomanga.core.network.interceptor.rateLimitHost as nekoLimitHost

fun OkHttpClient.Builder.rateLimitHost(
    httpUrl: HttpUrl,
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
) = nekoLimitHost(httpUrl, permits, period, unit)

fun OkHttpClient.Builder.rateLimitHost(
    httpUrl: HttpUrl,
    permits: Int,
    period: Duration = 1.seconds,
) = nekoLimitHost(httpUrl, permits, period.inWholeMilliseconds, TimeUnit.MILLISECONDS)

fun OkHttpClient.Builder.rateLimitHost(url: String, permits: Int, period: Duration = 1.seconds) =
    rateLimitHost(url.toHttpUrl(), permits, period)
