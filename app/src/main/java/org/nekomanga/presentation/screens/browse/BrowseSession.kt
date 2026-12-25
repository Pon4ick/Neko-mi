package org.nekomanga.presentation.screens.browse

import android.os.Bundle
import androidx.compose.ui.state.ToggleableState
import com.github.michaelbull.result.getOrElse
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.utils.MdSort
import eu.kanade.tachiyomi.util.manga.filterVisibility
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.repository.BrowseRepository
import org.nekomanga.domain.filter.QueryType
import org.nekomanga.domain.manga.Artwork
import org.nekomanga.domain.manga.DisplayManga
import org.nekomanga.mi.sources.CatalogLink
import org.nekomanga.mi.sources.selectedTags
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class Preview(val source: Source, val manga: SManga, val key: String)

internal data class Entry(val display: DisplayManga, val preview: Preview? = null)

internal class BrowseSession(
    scope: CoroutineScope,
    permits: Semaphore,
    private val state: MutableStateFlow<BrowseScreenState>,
    private val repository: BrowseRepository,
    private val preferences: PreferencesHelper,
    private val sources: Map<String, BrowseSource>,
    private val request: BrowseScreenState,
) {
    val previews = ConcurrentHashMap<Long, Preview>()
    private val filters = request.filters
    private val link =
        filters.query.text.trim().takeIf {
            it.startsWith("https://", true) && filters.queryMode == QueryType.Title
        }
    private val tags = filters.selectedTags()
    private val sort =
        if (link != null) MdSort.Best
        else filters.sort.firstOrNull { it.state }?.sort ?: MdSort.Best
    private val keys = request.selection.ifEmpty { request.sourceNames.keys }
    private val localSort = sort.titleOrder() && keys.any { it != DEX }
    private val pager = CatalogPager(scope, permits, keys, { it.display.url }, ::load, ::publish)

    fun next(retry: Boolean = false) {
        pager.request(retry, CatalogRuntime.deadline())
    }

    private suspend fun load(key: String, page: Int): CatalogPage<Entry>? {
        if (link != null) {
            val host = CatalogLink.host(link) ?: return CatalogPage(false, emptyList())
            if (key == DEX && host != "mangadex.org") return CatalogPage(false, emptyList())
            if (key != DEX) {
                val source =
                    sources[key]?.source as? HttpSource ?: return CatalogPage(false, emptyList())
                if (!CatalogLink.matches(host, source.baseUrl))
                    return CatalogPage(false, emptyList())
                return entries(sources.getValue(key), page, link, MdSort.Best, false)
            }
        }
        if (key == DEX) {
            if (link == null && filters.customTags.isNotEmpty()) return null
            val (more, items) =
                repository.getSearchPage(page, filters).getOrElse { error("MangaDex") }
            return CatalogPage(more, items.map { Entry(it) })
        }
        return entries(
            sources.getValue(key),
            page,
            filters.query.text.trim(),
            sort,
            keys.size > 1,
            native = request.nativeFilters[key]?.takeIf { request.selection.size == 1 },
            tags = tags,
        )
    }

    companion object {
        suspend fun entries(
            catalog: BrowseSource,
            page: Int,
            query: String,
            sort: MdSort,
            mixed: Boolean = true,
            collection: Boolean = false,
            native: Bundle? = null,
            tags: Map<String, ToggleableState> = emptyMap(),
        ): CatalogPage<Entry>? {
            val result =
                CatalogRuntime.page(catalog, page, query, sort, collection, native, tags)
                    ?: return null
            val favorites =
                if (ExtensionTitles.key(catalog.source.id) == catalog.key)
                    Injekt.get<MangaRepository>()
                        .getMangaByUrls(result.mangas.map { it.url })
                        .filter { it.source == catalog.source.id && it.favorite }
                        .map { it.url }
                        .toSet()
                else emptySet()
            val dates =
                if (mixed && (sort == MdSort.LatestUploads || sort == MdSort.OldestUploads))
                    ChapterDates.load(catalog, result.mangas)
                else emptyMap()
            return CatalogPage(
                result.hasNextPage,
                result.mangas.mapNotNull { manga ->
                    if (manga.url.isBlank()) return@mapNotNull null
                    val id = previewIds.decrementAndGet()
                    val cover = manga.thumbnail_url.orEmpty()
                    Entry(
                        DisplayManga(
                            mangaId = id,
                            url = manga.url,
                            originalTitle = manga.title,
                            userTitle = "",
                            inLibrary = manga.url in favorites,
                            currentArtwork =
                                Artwork(
                                    mangaId = id,
                                    cover = cover,
                                    originalCover = cover,
                                    extensionSource = catalog.source as? HttpSource,
                                ),
                            sourceLabel = catalog.label,
                            catalogKey = catalog.key,
                            uploadedAt = dates[manga.url] ?: 0L,
                        ),
                        Preview(catalog.source, manga, catalog.key),
                    )
                },
            )
        }
    }

    private fun publish(entries: List<Entry>, progress: CatalogProgress) {
        entries.forEach { entry -> entry.preview?.let { previews[entry.display.mangaId] = it } }
        state.update { old ->
            if (old.generation != request.generation) return@update old
            val holder = old.displayMangaHolder
            val updated =
                if (entries.isEmpty()) holder
                else {
                    val all =
                        sort.mergeCatalogs(
                            holder.allDisplayManga + entries.map { it.display },
                            keys,
                        )
                    holder.copy(
                        allDisplayManga = all,
                        filteredDisplayManga = all.filterVisibility(preferences),
                    )
                }
            old.copy(
                displayMangaHolder = updated,
                linkResult =
                    if (
                        link != null &&
                            !progress.busy &&
                            !progress.ready &&
                            progress.failed.isEmpty()
                    )
                        updated.allDisplayManga.singleOrNull()?.mangaId?.takeIf { it < 0 }
                    else null,
                initialLoading = progress.busy && updated.filteredDisplayManga.isEmpty(),
                pageLoading = progress.busy,
                endReached = !progress.ready,
                failed = progress.failed,
                unsupported = progress.unsupported,
                localTitleOrder = localSort,
            )
        }
    }
}

internal fun MdSort.mergeCatalogs(
    items: List<DisplayManga>,
    keys: Set<String>,
): List<DisplayManga> {
    if (keys.size == 1 && DEX in keys) return items
    if (titleOrder()) {
        val order = compareBy<DisplayManga, String>(String.CASE_INSENSITIVE_ORDER) { it.getTitle() }
        return items.sortedWith(if (this == MdSort.TitleDescending) order else order.reversed())
    }
    if (keys.size < 2) return items
    val groups = items.groupBy { it.catalogKey ?: DEX }
    val catalogs = keys.mapNotNull { groups[it] }
    return when (this) {
        MdSort.Best,
        MdSort.HighestRating,
        MdSort.LowestRating,
        MdSort.MostFollows,
        MdSort.LeastFollows -> {
            // Rebuild ranks across pages. Catalogs can return different page sizes.
            val queue = ArrayDeque(catalogs.map { it.iterator() })
            buildList(items.size) {
                while (queue.isNotEmpty()) {
                    val source = queue.removeFirst()
                    add(source.next())
                    if (source.hasNext()) queue.addLast(source)
                }
            }
        }
        MdSort.LatestUploads,
        MdSort.OldestUploads -> {
            val known = catalogs.flatten()
            known.sortedWith(
                compareBy<DisplayManga> { it.uploadedAt <= 0 }
                    .thenBy {
                        if (this == MdSort.LatestUploads) -it.uploadedAt else it.uploadedAt
                    },
            )
        }
        // Catalog creation dates and release years are not chapter timestamps.
        else -> catalogs.flatten()
    }
}
