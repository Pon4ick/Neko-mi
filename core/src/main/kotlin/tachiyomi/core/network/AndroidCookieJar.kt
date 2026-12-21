package tachiyomi.core.network

import android.webkit.CookieManager
import android.webkit.WebView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class AndroidCookieJar(
    provider: () -> CookieManager? = { CookieManager.getInstance() },
    internal val configure: (WebView) -> Unit = {},
) : CookieJar {
    private val manager by lazy(provider)
    internal val available
        get() = manager != null

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val urlString = url.toString()

        cookies.forEach { manager?.setCookie(urlString, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        return get(url)
    }

    fun get(url: HttpUrl): List<Cookie> {
        val cookies = manager?.getCookie(url.toString())

        return if (cookies != null && cookies.isNotEmpty()) {
            cookies.split(";").mapNotNull { Cookie.parse(url, it) }
        } else {
            emptyList()
        }
    }

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val urlString = url.toString()
        val cookies = manager?.getCookie(urlString) ?: return 0

        fun List<String>.filterNames(): List<String> {
            return if (cookieNames != null) {
                this.filter { it in cookieNames }
            } else {
                this
            }
        }

        return cookies
            .split(";")
            .map { it.substringBefore("=").trim() }
            .filterNames()
            .onEach { manager?.setCookie(urlString, "$it=;Max-Age=$maxAge") }
            .size
    }

    fun removeAll() {
        manager?.removeAllCookies {}
    }
}
