package org.nekomanga.presentation.screens.browse

import eu.kanade.tachiyomi.source.online.utils.MdSort
import eu.kanade.tachiyomi.ui.source.latest.DisplayScreenType
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Semaphore
import org.nekomanga.domain.manga.DisplayManga

// Popular New Titles also requires a creation-date cutoff. A popular feed alone cannot match it.
internal val collectionOrders =
    mapOf<DisplayScreenType, MdSort>(
        DisplayScreenType.LatestChapters to MdSort.LatestUploads,
        DisplayScreenType.RecentlyAdded to MdSort.RecentlyAdded,
    )

internal class CollectionPager(
    scope: CoroutineScope,
    permits: Semaphore,
    sort: MdSort,
    sources: Map<String, BrowseSource>,
    val previews: ConcurrentHashMap<Long, Preview>,
    dex: suspend (Int) -> CatalogPage<DisplayManga>,
    publish: (List<DisplayManga>, CatalogProgress) -> Unit,
) {
    private val pager =
        CatalogPager<Entry>(
            scope,
            permits,
            setOf(DEX) + sources.keys,
            { it.display.url },
            { key, page ->
                if (key == DEX) {
                    val result = dex(page)
                    CatalogPage(result.more, result.items.map { Entry(it) })
                } else
                    BrowseSession.entries(sources.getValue(key), page, "", sort, collection = true)
            },
        ) { entries, progress ->
            entries.forEach { entry -> entry.preview?.let { previews[entry.display.mangaId] = it } }
            publish(entries.map { it.display }, progress)
        }

    fun next(retry: Boolean = false) = pager.request(retry, CatalogRuntime.deadline())
}
