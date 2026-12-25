package eu.kanade.tachiyomi.network

import java.util.concurrent.TimeUnit
import okhttp3.CacheControl
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.RequestBody
import org.nekomanga.core.network.DELETE as nekoDelete
import org.nekomanga.core.network.GET as nekoGet
import org.nekomanga.core.network.POST as nekoPost
import org.nekomanga.core.network.PUT as nekoPut

private val emptyHeaders = Headers.Builder().build()
private val defaultCache = CacheControl.Builder().maxAge(10, TimeUnit.MINUTES).build()
private val emptyBody = FormBody.Builder().build()

fun GET(url: String, headers: Headers = emptyHeaders, cache: CacheControl = defaultCache) =
    nekoGet(url, headers, cache)

fun GET(url: HttpUrl, headers: Headers = emptyHeaders, cache: CacheControl = defaultCache) =
    GET(url.toString(), headers, cache)

fun POST(
    url: String,
    headers: Headers = emptyHeaders,
    body: RequestBody = emptyBody,
    cache: CacheControl = defaultCache,
) = nekoPost(url, headers, body, cache)

fun PUT(
    url: String,
    headers: Headers = emptyHeaders,
    body: RequestBody = emptyBody,
    cache: CacheControl = defaultCache,
) = nekoPut(url, headers, body, cache)

fun DELETE(
    url: String,
    headers: Headers = emptyHeaders,
    body: RequestBody = emptyBody,
    cache: CacheControl = defaultCache,
) = nekoDelete(url, headers, body, cache)
