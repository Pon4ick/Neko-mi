package org.nekomanga.presentation.screens.browse

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.online.utils.MdSort
import eu.kanade.tachiyomi.ui.source.latest.DisplayScreenType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.domain.manga.Artwork
import org.nekomanga.domain.manga.DisplayManga
import org.nekomanga.mi.integration.retainFailedRows

class CatalogPagerTest {
    @Test
    fun ambiguousSortDoesNotChangeSourceFilters() {
        val order =
            object : Filter.Select<String>("Sort by", arrayOf("Popular", "Rating", "Рейтинг")) {}
        val direction = object : Filter.Select<String>("Direction", arrayOf("Asc", "Desc")) {}
        assertFalse(FilterList(order, direction).applySort(MdSort.HighestRating))
        assertEquals(0, order.state)
        assertEquals(0, direction.state)
    }

    @Test
    fun selectOrderRequiresExplicitDirection() {
        val order =
            object : Filter.Select<String>("Sort by", arrayOf("Popular", "Date added", "Rating")) {}
        assertFalse(FilterList(order).applySort(MdSort.RecentlyAdded))
        val direction = object : Filter.Select<String>("Direction", arrayOf("Asc", "Desc")) {}
        val fields = FilterList(order, direction)
        assertTrue(fields.applySort(MdSort.RecentlyAdded))
        assertEquals(1, order.state)
        assertEquals(1, direction.state)
        assertTrue(fields.applySort(MdSort.LowestRating))
        assertEquals(2, order.state)
        assertEquals(0, direction.state)
    }

    @Test
    fun independentCursorsAndRetry() = runBlocking {
        val calls = mutableListOf<String>()
        val items = mutableListOf<String>()
        lateinit var progress: CatalogProgress
        val pager =
            CatalogPager<String>(
                this,
                Semaphore(2),
                setOf(DEX, "other", "unsupported"),
                { it },
                { key, page ->
                    calls.add("$key$page")
                    when (key) {
                        DEX ->
                            when (page) {
                                1 -> CatalogPage(true, listOf("same", "same"))
                                2 -> CatalogPage(true, listOf("same"))
                                else -> CatalogPage(false, listOf("last"))
                            }
                        "other" ->
                            if (calls.count { it == "other1" } == 1) error("offline")
                            else CatalogPage(false, listOf("same"))
                        else -> null
                    }
                },
            ) { fresh, p ->
                items.addAll(fresh)
                progress = p
            }
        pager.request().join()
        assertEquals(setOf("other"), progress.failed)
        assertEquals(setOf("unsupported"), progress.unsupported)
        assertTrue(progress.ready)
        pager.request(true).join()
        pager.request().join()
        pager.request().join()
        assertEquals(listOf("same", "same", "last"), items)
        assertEquals(
            listOf("MangaDex1", "other1", "unsupported1", "other1", "MangaDex2", "MangaDex3"),
            calls,
        )
        assertFalse(progress.busy || progress.ready)
    }

    @Test
    fun pageAppearsOnceInSelectionOrder() = runBlocking {
        val fast = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val pages = mutableListOf<List<String>>()
        var calls = 0
        val pager =
            CatalogPager<String>(
                this,
                Semaphore(2),
                setOf("slow", "fast"),
                { it },
                { key, _ ->
                    calls++
                    if (key == "slow") release.await() else fast.complete(Unit)
                    CatalogPage(false, listOf(key))
                },
            ) { fresh, _ ->
                if (fresh.isNotEmpty()) pages.add(fresh)
            }
        val job = pager.request()
        withTimeout(2000) { fast.await() }
        pager.request().join()
        assertTrue(pages.isEmpty())
        release.complete(Unit)
        job.join()
        assertEquals(listOf(listOf("slow", "fast")), pages)
        assertEquals(2, calls)
    }

    @Test
    fun concurrentSearchesSharePermitsAndReleaseThemOnCancellation() = runBlocking {
        val permits = Semaphore(3)
        val saturated = CompletableDeferred<Unit>()
        val sources = (listOf(DEX) + List(31) { "source-$it" }).toSet()
        var active = 0
        var peak = 0
        val results = mutableListOf<String>()
        fun search(obsolete: Boolean) =
            CatalogPager<String>(
                this,
                permits,
                sources,
                { it },
                { key, _ ->
                    active++
                    try {
                        peak = maxOf(peak, active)
                        if (active == 3) saturated.complete(Unit)
                        if (obsolete) awaitCancellation()
                        yield()
                        CatalogPage(false, listOf(key))
                    } finally {
                        active--
                    }
                },
            ) { items, _ ->
                results.addAll(items)
            }
        withTimeout(5000) {
            val old = search(true).request()
            saturated.await()
            val current = search(false).request()
            yield()
            old.cancelAndJoin()
            current.join()
        }
        assertEquals(3, peak)
        assertEquals(3, permits.availablePermits)
        assertEquals(sources.toList(), results)
    }

    @Test
    fun cancellationDropsBufferedSource() = runBlocking {
        val ready = CompletableDeferred<Unit>()
        val pager =
            CatalogPager<String>(
                this,
                Semaphore(2),
                keys,
                { it },
                { key, _ ->
                    if (key == DEX) awaitCancellation()
                    ready.complete(Unit)
                    CatalogPage(false, listOf(key))
                },
            ) { items, _ ->
                assertTrue(items.isEmpty())
            }
        val job = pager.request()
        withTimeout(2000) { ready.await() }
        job.cancelAndJoin()
    }

    @Test
    fun cancelledBatchCanReloadBothSourcesAtTheSamePage() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val published = mutableListOf<String>()
        var block = true
        val pager =
            CatalogPager<String>(
                this,
                Semaphore(2),
                keys,
                { it },
                { key, page ->
                    if (block && key == "small") {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                    CatalogPage(true, listOf("$key:$page"))
                },
            ) { items, _ ->
                published.addAll(items)
            }
        val job = pager.request()
        withTimeout(2000) { started.await() }
        job.cancelAndJoin()
        assertTrue(published.isEmpty())
        block = false
        pager.request().join()
        assertEquals(listOf("$DEX:1", "small:1"), published)
    }

    @Test
    fun sourceCancellationDoesNotBecomeAnOfflineFailure() = runBlocking {
        var busy = true
        val pager =
            CatalogPager<String>(
                this,
                Semaphore(2),
                keys,
                { it },
                { key, _ ->
                    if (key == "small") throw CancellationException()
                    CatalogPage(false, listOf(key))
                },
            ) { items, progress ->
                busy = progress.busy
                assertTrue(items.isEmpty() && progress.failed.isEmpty())
            }
        val job = pager.request()
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(busy)
    }

    @Test
    fun uploadsCompareAcrossPagesWithUnknownDatesLast() {
        val old = a.copy(uploadedAt = 100)
        val recent = b.copy(uploadedAt = 300)
        val middle = c.copy(uploadedAt = 200)
        val first = MdSort.LatestUploads.mergeCatalogs(listOf(old, recent, d), keys)
        assertEquals(
            listOf(recent, middle, old, d),
            MdSort.LatestUploads.mergeCatalogs(first + middle, keys),
        )
        assertEquals(
            listOf(old, middle, recent, d),
            MdSort.OldestUploads.mergeCatalogs(first + middle, keys),
        )
    }

    @Test
    fun unequalPagesUseAbsoluteSourceRanks() {
        val first = MdSort.Best.mergeCatalogs(listOf(b, a, c, e), keys)
        assertEquals(listOf(a, b, c, e), first)
        for (sort in listOf(MdSort.Best, MdSort.HighestRating, MdSort.MostFollows)) {
            assertEquals(listOf(a, b, c, d, e), sort.mergeCatalogs(first + d, keys))
        }
    }

    private val keys = linkedSetOf(DEX, "small")

    private fun item(id: Long, title: String, key: String? = null) =
        DisplayManga(id, false, Artwork(mangaId = id), id.toString(), title, "", catalogKey = key)

    private val a = item(1, "Zulu")
    private val b = item(-1, "Bravo", "small")
    private val c = item(2, "alpha")
    private val d = item(-2, "Charlie", "small")
    private val e = item(3, "Delta")

    @Test
    fun homeRefreshKeepsOnlyFailedSources() {
        val type = DisplayScreenType.LatestChapters
        val previous = listOf(HomePageManga(type, listOf(a, b, d.copy(catalogKey = "other"))))
        val rows = mutableListOf(HomePageManga(type, listOf(c)))
        rows.retainFailedRows(previous, false, mapOf(type to setOf("small")))
        assertEquals(listOf(c, b), rows.single().displayManga)
        rows.clear()
        rows.retainFailedRows(previous, true, emptyMap())
        assertEquals(listOf(a), rows.single().displayManga)
        rows.clear()
        rows.retainFailedRows(previous, false, emptyMap())
        assertTrue(rows.isEmpty())
    }

    @Test
    fun chronologicalFeedsKeepServerOrderAcrossPages() {
        for (sort in listOf(MdSort.LatestUploads, MdSort.RecentlyAdded, MdSort.YearDescending)) {
            assertEquals(listOf(a, c, b, d), sort.mergeCatalogs(listOf(b, a, d, c), keys))
        }
    }

    @Test
    fun titleOrderComparesAllLoadedItems() {
        val items = listOf(a, b, c, d)
        assertEquals(listOf(c, b, d, a), MdSort.TitleDescending.mergeCatalogs(items, keys))
        assertEquals(listOf(a, d, b, c), MdSort.TitleAscending.mergeCatalogs(items, keys))
    }

    @Test
    fun recognizedSortOnly() {
        val field = object : Filter.Sort("order", arrayOf("Title", "Рейтинг")) {}
        val filters = FilterList(listOf(field))
        assertFalse(filters.applySort(MdSort.LatestUploads))
        assertNull(field.state)
        assertTrue(filters.applySort(MdSort.HighestRating))
        assertEquals(Filter.Sort.Selection(1, false), field.state)
        assertTrue(filters.applySort(MdSort.LowestRating))
        assertEquals(Filter.Sort.Selection(1, true), field.state)
    }
}
