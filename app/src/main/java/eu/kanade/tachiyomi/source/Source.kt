package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.data.database.models.SourceArtwork
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import okhttp3.Response
import rx.Observable

/** A basic interface for creating a source. It could be an online source, a local source, etc... */
interface Source {

    /** Id for the source. Must be unique. */
    val id: Long

    /** Name of the source. */
    val name: String

    val lang: String
        get() = ""

    val language: String
        get() =
            when (lang) {
                "all" -> "mul"
                "",
                "other" -> "und"
                else -> lang
            }

    val supportsLatest: Boolean
        get() = false

    fun getFilterList() = FilterList()

    suspend fun getPopularManga(page: Int): MangasPage

    suspend fun getLatestUpdates(page: Int): MangasPage

    suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage

    suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate

    fun fetchMangaDetails(manga: SManga): Observable<SManga> = throw UnsupportedOperationException()

    fun fetchChapterList(manga: SManga): Observable<List<SChapter>> =
        throw UnsupportedOperationException()

    fun fetchPageList(chapter: SChapter): Observable<List<Page>> =
        throw UnsupportedOperationException()

    /**
     * Returns an observable with the list of pages a chapter has.
     *
     * @param chapter the chapter.
     */
    suspend fun getPageList(chapter: SChapter): List<Page>

    suspend fun getImage(page: Page): Response
}

data class MangaDetailChapterInformation(
    val sManga: SManga? = null,
    val sourceArtwork: List<SourceArtwork> = emptyList(),
    val sChapters: List<SChapter>,
)
