package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.nekomanga.constants.MdConstants
import org.nekomanga.data.extensions.ExtensionTitles

internal object SourceLinks {
    fun share(manga: Manga): String? {
        if (SourceResolver.supportsDexAccount(manga)) return MdConstants.baseUrl + manga.url
        return extension(manga) { ExtensionTitles.resolve(manga.source) as? HttpSource }
    }

    fun extension(manga: Manga, resolve: () -> HttpSource?): String? =
        try {
            (resolve()?.getMangaUrl(manga) ?: manga.url)
                .toHttpUrlOrNull()
                ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                ?.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (_: LinkageError) {
            null
        } catch (_: Exception) {
            null
        }
}
