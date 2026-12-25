package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.source.model.SChapter
import org.junit.Assert.*
import org.junit.Test

class ProgressiveResultsTest {
    private val first = Candidate("one", "/title", "Winter Garden", "", 77)
    private val second = Candidate("two", "/title", "Winter Garden", "", 98)
    private val third = Candidate("one", "/other", "Winter Garden", "", 94)

    @Test
    fun partialBatchesPreservePositionsAndOnlyFinalResultsRemoveMissingSourceRows() {
        val initial = listOf(first).appendResults(listOf(second))
        val partial = initial.appendResults(listOf(third))
        assertEquals(listOf(first, second, third), partial)
        val improved = first.copy(score = 99)
        val repeated = partial.appendResults(listOf(third, improved, improved))
        assertEquals(listOf(improved, second, third), repeated)
        val reviewed = DiscoveryPage(repeated, 1, 0).reviewed(improved, first)
        assertEquals(listOf(first, second, third), reviewed.items)
        assertEquals(
            listOf(second, third),
            reviewed.items.appendResults(listOf(third), completedSource = "one"),
        )
    }

    @Test
    fun olderSearchBatchCannotUndoComparisonButNewPreviewCanReplaceIt() {
        val compared =
            first.copy(checked = 100, releases = Releases(2, listOf(1f, 2f), 500, setOf("ja")))
        val stale = listOf(compared).appendResults(listOf(first.copy(stale = true)))
        assertEquals(listOf(compared.copy(stale = true)), stale)
        val refresh = first.copy(previewId = first.previewId - 100)
        assertEquals(listOf(refresh), stale.appendResults(listOf(refresh)))
    }

    @Test
    fun rejectedPreviewStaysOutOfLateBatchesWithoutBlockingOtherProvidersOrNewSearches() {
        val page =
            DiscoveryPage(listOf(first, second), 1, 0).reviewed(first, first.copy(score = 74))
        assertEquals(listOf(second), page.items)
        val late =
            page.items.appendResults(
                listOf(first, third),
                completedSource = "one",
                rejected = page.rejected,
            )
        assertEquals(listOf(second, third), late)
        val cache = DiscoveryCache()
        val key =
            DiscoveryKey(
                1,
                2,
                "/title",
                first.metadata,
                emptySet(),
                AlternativeSettings(),
                emptySet(),
                emptySet(),
            )
        cache.write(key, page)
        val next = requireNotNull(cache.read(key))
        assertEquals(
            listOf(second, first),
            next.items.appendResults(listOf(first), rejected = next.rejected),
        )
    }

    @Test
    fun confirmedLanguagesComeOnlyFromDistinctAvailableReleases() {
        fun row(path: String, code: String?) =
            SChapter.create().apply {
                url = path
                language = code
                chapter_number = 1f
            }
        val rows =
            listOf(
                row("/first", " EN "),
                row("/first", "de"),
                row("/second", "en"),
                row("/third", "pt-BR"),
                row("/locked", "ja").apply { isUnavailable = true },
                row("", "fr"),
            )
        val unknown =
            listOf(null, "", "  ", "ALL", "mul", "other", "und").mapIndexed { i, code ->
                row("/unknown/$i", code)
            }
        assertTrue(unknown.releases().languages.isEmpty())
        assertEquals(setOf("en", "pt-br"), (rows + unknown).releases().languages)
        assertEquals(setOf("en"), rows.releases(setOf("en", "ru"), dex = true).languages)
    }
}
