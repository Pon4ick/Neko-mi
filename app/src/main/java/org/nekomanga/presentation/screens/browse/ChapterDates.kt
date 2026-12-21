package org.nekomanga.presentation.screens.browse

import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.util.CatalogDeadline
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.nekomanga.mi.sources.CatalogCache

/** Share short-lived chapter dates between the home row and its expanded collection. */
internal object ChapterDates {
    private val cache = CatalogCache<String, Long>(512)

    fun clear(key: String?) = cache.clear(key)

    suspend fun load(catalog: BrowseSource, mangas: List<SManga>): Map<String, Long> {
        val titles = mangas.filter { it.url.isNotBlank() }.distinctBy { it.url }
        val dates = LongArray(titles.size)
        val lifetime = CatalogRuntime.lifetime
        val saving = CatalogRuntime.saving
        val session = catalog.cacheSession
        val next = AtomicInteger()
        // A slow chapter endpoint must not turn a successful catalog page into an error.
        withTimeoutOrNull(CatalogDeadline.chapterBudgetMillis()) {
            repeat(minOf(titles.size, CatalogRuntime.parallel)) {
                launch {
                    while (true) {
                        val index = next.getAndIncrement()
                        val manga = titles.getOrNull(index) ?: break
                        dates[index] =
                            cache.get(session, manga.url, lifetime) {
                                if (saving) null else fetch(catalog, manga)
                            } ?: 0L
                    }
                }
            }
        }
        return titles.indices.associate { titles[it].url to dates[it] }
    }

    private suspend fun fetch(catalog: BrowseSource, manga: SManga): Long? =
        CatalogRuntime.permits.withPermit {
            currentCoroutineContext().ensureActive()
            try {
                withTimeoutOrNull(CatalogDeadline.chapterBudgetMillis()) {
                    catalog.source
                        .getMangaUpdate(manga, emptyList(), false, true)
                        .chapters()
                        ?.maxOfOrNull { it.date_upload }
                        ?.takeIf { it > 0 }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
        }
}
