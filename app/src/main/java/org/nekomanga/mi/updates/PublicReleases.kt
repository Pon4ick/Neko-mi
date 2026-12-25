package org.nekomanga.mi.updates

import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.nekomanga.BuildConfig

internal val PUBLIC_RELEASES_ENABLED = BuildConfig.PUBLIC_RELEASES_ENABLED

internal object PublicReleases {
    private const val REPOSITORY = "Pon4ick/Neko-mi"
    private const val ROOT = "https://github.com/$REPOSITORY/releases"
    private const val ASSET = "Neko-mi-universal.apk"
    private val tagPattern = Regex("nekomi-([1-9][0-9]{0,9})-([A-Za-z0-9][A-Za-z0-9._-]{0,99})")
    private val json = Json { ignoreUnknownKeys = true }
    val origin = ROOT.toHttpUrl()

    fun page(code: Int, version: String) = "$ROOT/tag/nekomi-$code-$version"

    @Serializable
    private data class Asset(
        @SerialName("name") val name: String,
        @SerialName("browser_download_url") val url: String,
        @SerialName("state") val state: String,
    )

    @Serializable
    private data class Entry(
        @SerialName("tag_name") val tag: String,
        @SerialName("draft") val draft: Boolean,
        @SerialName("prerelease") val preview: Boolean,
        @SerialName("body") val notes: String?,
        @SerialName("assets") val assets: List<Asset>,
    ) {
        fun release(): MiRelease? {
            if (draft || !tag.startsWith("nekomi-")) return null
            val (code, version) = requireNotNull(tagPattern.matchEntire(tag)).destructured
            val asset = requireNotNull(assets.singleOrNull { it.name == ASSET })
            require(asset.state == "uploaded" && asset.url == "$ROOT/download/$tag/$ASSET")
            return MiRelease(
                PACKAGE,
                if (preview) PREVIEW else STABLE,
                code.toInt(),
                version,
                requireNotNull(notes),
                asset.url,
                page(code.toInt(), version),
            )
        }
    }

    suspend fun list(load: suspend (HttpUrl) -> String): List<MiRelease> {
        val result = mutableListOf<MiRelease>()
        for (page in 1..10) {
            val url =
                "https://api.github.com/repos/$REPOSITORY/releases?per_page=30&page=$page"
                    .toHttpUrl()
            val entries = json.decodeFromString<List<Entry>>(load(url))
            entries.mapNotNullTo(result) { it.release() }
            if (entries.size < 30) return result
        }
        throw IllegalArgumentException("Incomplete release list")
    }

    fun allowedAsset(url: HttpUrl) =
        url.isHttps &&
            url.host == "release-assets.githubusercontent.com" &&
            url.port == 443 &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.fragment == null &&
            url.encodedPath.startsWith("/github-production-release-asset/")

    // Keep signed redirect URLs out of shared cookies, interceptors and logs.
    val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                val response = chain.proceed(request)
                if (!response.isRedirect || !request.url.toString().startsWith("$ROOT/download/"))
                    return@addInterceptor response
                val location = response.use {
                    it.header("Location")?.let { value -> request.url.resolve(value) }
                }
                if (location == null || !allowedAsset(location))
                    throw IOException("Invalid release redirect")
                chain.proceed(Request.Builder().url(location).build())
            }
            .build()
    }
}

internal fun OkHttpClient.updateClient() =
    if (PUBLIC_RELEASES_ENABLED) PublicReleases.client else this
