package org.nekomanga.data.extensions

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import okio.buffer
import okio.gzip

@Serializable
internal data class ExtensionPackage(
    @SerialName("name") val name: String,
    @SerialName("pkg") val id: String,
    @SerialName("lang") val language: String,
    @SerialName("version") val version: String,
    @SerialName("code") val code: Long,
    @SerialName("apk") val apk: String,
    @Transient val signer: String? = null,
    @Transient val icon: String? = null,
)

internal fun safeIcon(value: String?) =
    value
        ?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
        ?.toString()

internal data class RepositoryCatalogData(
    val packages: List<ExtensionPackage>,
    val name: String? = null,
    val icon: String? = null,
)

@Serializable
private data class LegacyRepository(@SerialName("meta") val meta: Metadata) {
    @Serializable
    data class Metadata(
        @SerialName("name") val name: String? = null,
        @SerialName("iconUrl") val icon: String? = null,
    )
}

internal fun repositoryName(address: String): String {
    val url = address.toHttpUrl()
    val path = url.pathSegments.dropLast(1).filter { it.isNotBlank() }
    return when (url.host) {
        "github.com",
        "www.github.com",
        "raw.githubusercontent.com",
        "raw.github.com" -> path.getOrNull(1)?.removeSuffix(".git")
        "cdn.jsdelivr.net" -> path.getOrNull(2)?.substringBefore('@')
        else ->
            if (url.host.endsWith(".github.io"))
                path.firstOrNull() ?: url.host.removeSuffix(".github.io")
            else path.lastOrNull()
    }?.takeIf { it.isNotBlank() } ?: url.host
}

internal object ExtensionIndex {
    private val json = Json { ignoreUnknownKeys = true }
    // Repository requests must not carry account cookies or MangaDex headers.
    internal val client by lazy {
        OkHttpClient.Builder().followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
    }
    private const val maxBytes = 8L * 1024 * 1024
    private val packageId = Regex("[a-zA-Z]\\w*(\\.[a-zA-Z]\\w*)+")

    fun canonicalUrl(input: String): String? {
        val url = input.trim().toHttpUrlOrNull() ?: return null
        if (
            !url.isHttps ||
                url.username.isNotEmpty() ||
                url.password.isNotEmpty() ||
                url.query != null ||
                url.fragment != null ||
                url.pathSegments.last() !in
                    setOf("repo.json", "index.min.json", "index.pb", "index.json")
        )
            return null
        return if (url.pathSegments.last() == "repo.json") url.resolve("index.min.json")?.toString()
        else url.toString()
    }

    fun parse(body: String): List<ExtensionPackage> {
        return validate(json.decodeFromString<List<ExtensionPackage>>(body), legacy = true)
    }

    private fun validate(entries: List<ExtensionPackage>, legacy: Boolean): List<ExtensionPackage> {
        val ids = mutableSetOf<String>()
        for (entry in entries) {
            require(entry.id.matches(packageId) && ids.add(entry.id))
            require(
                entry.code > 0 &&
                    entry.version.isNotBlank() &&
                    entry.language.isNotBlank() &&
                    entry.name.isNotBlank(),
            )
            if (legacy) require(entry.apk.endsWith(".apk") && entry.apk.none { it in "/\\?#%" })
        }
        return entries.sortedBy { it.name.lowercase() }
    }

    fun read(url: String, raw: BufferedSource) = readCatalog(url, raw).packages

    fun readCatalog(url: String, raw: BufferedSource): RepositoryCatalogData {
        val source =
            if (raw.request(2) && raw.peek().readShort().toInt() == 0x1f8b) raw.gzip().buffer()
            else raw
        return source.use {
            require(!it.request(maxBytes + 1))
            if (url.endsWith("/index.min.json")) {
                val base = url.toHttpUrl()
                return RepositoryCatalogData(
                    parse(it.readUtf8()).map { pkg ->
                        pkg.copy(icon = base.resolve("icon/${pkg.id}.png")?.toString())
                    },
                )
            }
            val store =
                if (url.endsWith(".pb"))
                    ProtoBuf.decodeFromByteArray<StoreIndex>(it.readByteArray())
                else json.decodeFromString<StoreIndex>(it.readUtf8())
            RepositoryCatalogData(
                validate(
                    store.extensionList.extensions.map { item ->
                        item.toPackage().copy(signer = store.signingKey)
                    },
                    legacy = false,
                ),
                store.name?.trim()?.takeIf { name -> name.isNotEmpty() },
                safeIcon(store.icon),
            )
        }
    }

    suspend fun fetch(url: String) = fetchCatalog(url).packages

    suspend fun legacyMetadata(url: String): LegacyRepositoryInfo? =
        withContext(Dispatchers.IO) {
            val endpoint = requireNotNull(url.toHttpUrl().resolve("repo.json"))
            try {
                client.newCall(Request.Builder().url(endpoint).build()).execute().use { response ->
                    val source = response.body.source()
                    if (!response.isSuccessful || source.request(65537)) return@withContext null
                    val meta = json.decodeFromString<LegacyRepository>(source.readUtf8()).meta
                    LegacyRepositoryInfo(
                        meta.name?.trim()?.takeIf { it.isNotEmpty() },
                        safeIcon(meta.icon),
                    )
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }

    data class LegacyRepositoryInfo(val name: String?, val icon: String?)

    suspend fun fetchCatalog(url: String) =
        withContext(Dispatchers.IO) {
            require(canonicalUrl(url) == url)
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                readCatalog(url, response.body.source())
            }
        }
}
