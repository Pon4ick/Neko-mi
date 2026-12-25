package org.nekomanga.presentation.screens.browse

import android.os.Bundle
import androidx.compose.ui.state.ToggleableState
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.online.utils.MdSort
import eu.kanade.tachiyomi.util.CatalogDeadline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.mi.sources.CatalogCache
import org.nekomanga.mi.sources.CatalogSession
import org.nekomanga.mi.sources.CatalogTags

internal val BrowseSource.cacheSession
    get() = CatalogSession(key, version, generation)

internal object CatalogRuntime {
    private val options by lazy { MiOptions() }
    private val pools = listOf(2, 4, 6, 8).associateWith { Semaphore(it) }
    val parallel
        get() = options.parallel.get().takeIf { it in pools } ?: 4

    val permits
        get() = pools[parallel] ?: pools.getValue(4)

    val saving
        get() = options.saver.get()

    val lifetime
        get() = options.cacheMinutes.get().coerceIn(0, 60) * 60_000_000_000L

    fun deadline() =
        CatalogDeadline(
            options.timeout.get().coerceIn(3, 30) * 1000L,
            options.dates.get().coerceIn(1, 30) * 1000L,
        )

    private val pages = CatalogCache<MdSort, MangasPage>(64)

    suspend fun page(
        source: BrowseSource,
        page: Int,
        query: String,
        sort: MdSort,
        collection: Boolean,
        native: Bundle? = null,
        tags: Map<String, ToggleableState> = emptyMap(),
    ): MangasPage? {
        if (tags.isNotEmpty() || native != null && !native.isEmpty)
            return permits.withPermit {
                val source = source.source
                if (
                    tags.isEmpty() &&
                        native?.getBoolean("latest") == true &&
                        query.isBlank() &&
                        source.supportsLatest
                )
                    return@withPermit source.getLatestUpdates(page)
                val fields = source.getFilterList()
                if (sort != MdSort.Best && !fields.applySort(sort) && !sort.titleOrder())
                    return@withPermit null
                if (native != null) fields.applySelection(native)
                if (tags.isNotEmpty() && !CatalogTags(fields).applyToSource(tags))
                    return@withPermit null
                source.getSearchManga(page, query, fields)
            }
        suspend fun fetch() = permits.withPermit { source.source.catalogPage(page, query, sort) }
        if (!collection || page != 1 || query.isNotBlank()) return fetch()
        return pages.get(source.cacheSession, sort, lifetime) { fetch() }
    }

    fun clear(key: String? = null) {
        pages.clear(key)
        ChapterDates.clear(key)
    }
}

internal data class ExtensionFailure(val time: Long, val source: String, val kind: String)

internal object ExtensionFailures {
    val history = MutableStateFlow<List<ExtensionFailure>>(emptyList())

    // Never retain messages, request URLs or response bodies.
    fun record(source: String, cause: Throwable? = null) {
        val event =
            ExtensionFailure(
                System.currentTimeMillis(),
                source.substringBefore(':'),
                cause?.javaClass?.simpleName ?: "Timeout",
            )
        history.update { listOf(event) + it.take(49) }
    }
}
