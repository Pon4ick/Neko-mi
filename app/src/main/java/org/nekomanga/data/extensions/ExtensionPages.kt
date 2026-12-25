package org.nekomanga.data.extensions

import android.app.Application
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.nekomanga.R
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal inline fun Manga.pageSource(builtIn: () -> HttpSource): HttpSource =
    if (isDex(source, url)) builtIn() else ExtensionPages(source)

internal fun HttpSource.imageKey(url: String) = if (this is ExtensionPages) "$id:$url" else url

// Resolve only when fetching online. Queue restoration and offline reading need no APK.
internal class ExtensionPages(override val id: Long) : HttpSource() {
    override val baseUrl = ""
    override val supportsLatest = false
    override val name
        get() = SourceOptions(Injekt.get<Application>()).name(id) ?: id.toString()

    private val source
        get() =
            ExtensionTitles.resolve(id)
                ?: throw IOException(
                    Injekt.get<Application>().getString(R.string.mi_source_failed, name),
                )

    override val lang
        get() = source.lang

    override suspend fun getPageList(chapter: SChapter) = source.getPageList(chapter)

    override suspend fun getImageUrl(page: Page) =
        (source as? HttpSource)?.getImageUrl(page) ?: page.url

    override suspend fun getImage(page: Page): Response {
        val http = source as? HttpSource
        if (http != null) return http.getImage(page)
        val url = requireNotNull(page.imageUrl).toHttpUrl()
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
        return network
            .forSource(source)
            .extensionClient
            .newCall(Request.Builder().url(url).build())
            .awaitSuccess()
    }
}
