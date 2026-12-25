package eu.kanade.tachiyomi.network

import okhttp3.CookieJar
import okhttp3.HttpUrl
import tachiyomi.core.network.AndroidCookieJar as NekoCookies

class AndroidCookieJar(private val cookies: NekoCookies = NekoCookies()) : CookieJar by cookies {
    fun get(url: HttpUrl) = cookies.get(url)

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int =
        cookies.remove(url, cookieNames, maxAge)

    fun removeAll() = cookies.removeAll()
}
