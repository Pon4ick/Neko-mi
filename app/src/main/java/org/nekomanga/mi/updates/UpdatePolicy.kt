package org.nekomanga.mi.updates

import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.data.updater.Release
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.nekomanga.BuildConfig
import org.nekomanga.R
import tachiyomi.core.network.await

internal const val PACKAGE = "org.nekomanga.nekomi"
internal const val STABLE = "stable"
internal const val PREVIEW = "preview"

internal fun PreferencesHelper.updateChannel() =
    preferenceStore.getString("mi_update_channel", if (BuildConfig.IS_PREVIEW) PREVIEW else STABLE)

@Serializable
internal data class MiRelease(
    @SerialName("package") val packageId: String,
    @SerialName("channel") val channel: String,
    @SerialName("versionCode") val code: Int,
    @SerialName("versionName") override val version: String,
    @SerialName("notes") override val info: String,
    @SerialName("apk") override val downloadLink: String,
    @SerialName("page") override val releaseLink: String,
) : Release {
    fun eligible(channelPreference: String) =
        channel == STABLE || (channel == PREVIEW && channelPreference == PREVIEW)
}

internal class UpdateFailure(val messageId: Int) : Exception()

internal fun HttpUrl.trustedBy(feed: HttpUrl) =
    isHttps &&
        host == feed.host &&
        port == feed.port &&
        username.isEmpty() &&
        password.isEmpty() &&
        query == null &&
        fragment == null

internal suspend fun selectUpdate(
    feed: HttpUrl?,
    channel: String,
    installed: Int,
    load: suspend (HttpUrl) -> String,
): MiRelease? {
    if (feed == null) throw UpdateFailure(R.string.mi_updates_unconfigured)
    try {
        require(feed.trustedBy(feed))
        val releases =
            if (feed == PublicReleases.origin) PublicReleases.list(load)
            else Json.decodeFromString<List<MiRelease>>(load(feed))
        require(releases.distinctBy { it.code }.size == releases.size)
        releases.forEach {
            require(it.packageId == PACKAGE && it.channel in setOf(STABLE, PREVIEW))
            require(
                it.code in 1..2100000000 &&
                    it.version.isNotBlank() &&
                    it.version.length <= 100 &&
                    it.info.isNotBlank(),
            )
            require(
                it.downloadLink.length <= 1024 &&
                    it.downloadLink.endsWith(".apk") &&
                    it.downloadLink.toHttpUrl().trustedBy(feed),
            )
            require(it.releaseLink.toHttpUrl().trustedBy(feed))
        }
        return releases
            .filter { it.code > installed && it.eligible(channel) }
            .maxByOrNull { it.code }
    } catch (error: IOException) {
        throw UpdateFailure(R.string.mi_updates_network)
    } catch (error: IllegalArgumentException) {
        throw UpdateFailure(R.string.mi_updates_invalid)
    }
}

// Only a reviewed delivery configuration may supply this URL. Never take it from an intent.
internal object UpdateFeed {
    private val endpoint: HttpUrl? = null

    suspend fun latest(client: OkHttpClient, channel: String, installed: Int) =
        selectUpdate(
            if (PUBLIC_RELEASES_ENABLED) PublicReleases.origin else endpoint,
            channel,
            installed,
        ) { url ->
            client
                .updateClient()
                .newBuilder()
                .followRedirects(false)
                .build()
                .newCall(Request.Builder().url(url).build())
                .await()
                .use { response ->
                    if (response.code in setOf(401, 403, 404))
                        throw UpdateFailure(R.string.mi_updates_access)
                    if (!response.isSuccessful) throw IOException()
                    require(!response.body.source().request(1024L * 1024))
                    response.body.string()
                }
        }
}
