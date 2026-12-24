package org.nekomanga.mi.sources

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object CatalogLink {
    fun host(text: String): String? {
        val url = text.toHttpUrlOrNull() ?: return null
        if (
            !url.isHttps ||
                url.port != 443 ||
                url.username.isNotEmpty() ||
                url.password.isNotEmpty() ||
                url.encodedPath == "/"
        )
            return null
        return url.host.removePrefix("www.")
    }

    fun matches(host: String, base: String): Boolean =
        base.toHttpUrlOrNull()?.host?.removePrefix("www.") == host
}
