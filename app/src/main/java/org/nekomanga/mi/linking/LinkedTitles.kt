package org.nekomanga.mi.linking

import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.manga.MangaConstants.MangaDetailScreenState
import eu.kanade.tachiyomi.ui.manga.MangaResult
import eu.kanade.tachiyomi.ui.manga.MangaUpdateCoordinator
import eu.kanade.tachiyomi.util.chapter.isAvailable
import eu.kanade.tachiyomi.util.manga.toDisplayManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import org.nekomanga.constants.MdConstants
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.repository.ChapterRepository
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.domain.manga.toMangaItem
import org.nekomanga.mi.sources.ChapterVisibility
import org.nekomanga.mi.sources.SourceResolver
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun Manga.sourceName() =
    if (SourceResolver.supportsDexAccount(this)) MdConstants.name else ExtensionTitles.label(source)

internal fun Manga.caption() = "${sourceName()} · ${toDisplayManga().getTitle()}"

internal class LinkedTitles(val group: TitleGroup, val titles: Map<Long, Manga>) {
    fun display(state: MangaDetailScreenState): MangaDetailScreenState {
        val data = titles.getValue(group.metadata)
        val cover = titles.getValue(group.cover)
        return state.copy(
            manga =
                state.manga.copy(
                    currentTitle = data.toDisplayManga().getTitle(),
                    currentDescription = data.description.orEmpty(),
                    author = data.author.orEmpty(),
                    artist = data.artist.orEmpty(),
                    genres = data.genre?.split(',')?.map { it.trim() }.orEmpty(),
                    status = data.status,
                    currentArtwork = cover.toDisplayManga().currentArtwork,
                ),
        )
    }
}

internal data class Release(
    val owner: Manga,
    val chapter: Chapter,
    val local: Boolean,
    val available: Boolean,
)

internal fun combineReleases(lists: Array<List<Release>>) =
    lists
        .flatMap { it }
        .filter { it.owner.id == it.chapter.manga_id }
        .sortedByDescending { it.chapter.chapter_number }

internal fun accessible(local: Boolean, online: Boolean, chapter: Chapter) =
    local ||
        (online &&
            chapter.isAvailable(false) &&
            chapter.scanlator !in MdConstants.UnsupportedOfficialGroupList)

internal suspend fun <T> updateSeparately(items: List<T>, update: suspend (T) -> Boolean): List<T> =
    items.filterNot {
        try {
            update(it)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

internal class TitleLinkStore(
    db: AppDatabase = Injekt.get(),
    val manga: MangaRepository = Injekt.get(),
    private val chapters: ChapterRepository = Injekt.get(),
    val downloads: DownloadManager = Injekt.get(),
) {
    val links = db.links()

    fun observe(id: Long) =
        links
            .observe()
            .map { rows -> rows.groups().find { id in it.members } }
            .distinctUntilChanged()
            .flatMapLatest { group ->
                if (group == null) flowOf(null)
                else
                    combine(group.members.map { manga.observeMangaById(it) }) { values ->
                        if (values.any { it == null }) null
                        else LinkedTitles(group, values.filterNotNull().associateBy { it.id!! })
                    }
            }
            .flowOn(Dispatchers.IO)

    fun releases(linked: LinkedTitles) =
        combine(
                linked.titles.values.map { owner ->
                    combine(
                        chapters.observeChaptersForManga(owner.id!!),
                        downloads.downloadCacheUpdatedFlow.onStart { emit(Unit) },
                        ExtensionTitles.generation(owner.source),
                    ) { list, _, _ ->
                        val online =
                            SourceResolver.supportsDexAccount(owner) ||
                                ExtensionTitles.resolve(owner.source) != null
                        list
                            .filter { ChapterVisibility.visible(owner, it) }
                            .map { chapter ->
                                val local = downloads.isChapterDownloaded(chapter, owner)
                                Release(owner, chapter, local, accessible(local, online, chapter))
                            }
                    }
                },
            ) { lists ->
                combineReleases(lists)
            }
            .flowOn(Dispatchers.IO)

    suspend fun refresh(titles: List<Manga>) =
        withContext(Dispatchers.IO) {
            updateSeparately(titles) { owner ->
                var failed = false
                MangaUpdateCoordinator().update(owner.toMangaItem(), false).collect {
                    if (it is MangaResult.Error) failed = true
                }
                !failed
            }
        }
}
