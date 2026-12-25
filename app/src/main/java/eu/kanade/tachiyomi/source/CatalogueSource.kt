// Adapted from https://github.com/mihonapp/mihon (source-api).
// Copyright Tachiyomi and Mihon contributors, Apache-2.0.
package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.network.awaitSingle
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import rx.Observable

interface CatalogueSource : Source {
    fun fetchPopularManga(page: Int): Observable<MangasPage> = throw UnsupportedOperationException()

    fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> =
        throw UnsupportedOperationException()

    fun fetchLatestUpdates(page: Int): Observable<MangasPage> =
        throw UnsupportedOperationException()

    override suspend fun getPopularManga(page: Int) = fetchPopularManga(page).awaitSingle()

    override suspend fun getLatestUpdates(page: Int) = fetchLatestUpdates(page).awaitSingle()

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) =
        fetchSearchManga(page, query, filters).awaitSingle()

    override suspend fun getPageList(chapter: SChapter) = fetchPageList(chapter).awaitSingle()

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ) =
        SMangaUpdate(
            manga = { if (fetchDetails) fetchMangaDetails(manga).awaitSingle() else manga },
            chapters = { if (fetchChapters) fetchChapterList(manga).awaitSingle() else chapters },
        )
}

interface UnmeteredSource

interface ResolvableSource {
    fun isResolvable(url: String): Boolean

    suspend fun resolve(url: String): Resource

    sealed interface Resource {
        class Manga(val manga: SManga, val chapter: SChapter? = null) : Resource
    }
}
