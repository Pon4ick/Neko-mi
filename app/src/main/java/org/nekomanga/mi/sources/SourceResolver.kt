package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.online.utils.MdUtil

/** Only original Neko rows may use MangaDex aliases and account operations. */
internal object SourceResolver {
    fun isMangaDex(id: Long, url: String) =
        id in SourceManager.possibleIds ||
            (id == SourceManager.UNSET_SOURCE && MdUtil.isMangaUrl(url))

    fun supportsDexAccount(manga: Manga) = isMangaDex(manga.source, manga.url)

    fun lookupUrls(id: Long, url: String, aliases: (String) -> List<String>) =
        if (isMangaDex(id, url)) aliases(url) else listOf(url)
}
