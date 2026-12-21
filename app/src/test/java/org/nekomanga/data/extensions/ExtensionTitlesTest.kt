package org.nekomanga.data.extensions

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceManager
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionTitlesTest {
    @Test
    fun webViewReturnDiscardsOnlyTheAffectedSessionEvenDuringDiscovery() {
        val instances = SourceInstances()
        val other = mockk<Source>()
        val stale = mockk<Source>()
        val fresh = mockk<Source>()
        instances.get(2, "package") { other }
        assertNull(
            instances.get(1, "package") {
                instances.invalidate(1)
                stale
            },
        )
        assertNull(instances.get(1, "package") { null })
        assertSame(fresh, instances.get(1, "package") { fresh })
        assertSame(fresh, instances.get(1, "package") { error("Already refreshed") })
        assertSame(other, instances.get(2, "package") { error("Unrelated session") })
        assertNull(instances.get(1, "updated") { null })
    }

    private val url = "/title/01234567-89ab-cdef-0123-456789abcdef"

    @Test
    fun partialDetailsKeepCatalogCoverAndUseStructuredTags() {
        val entry =
            Manga.create(url, "Title", 12345L).apply {
                thumbnail_url = "https://example.org/cover.jpg"
                author = "Author"
            }
        val details =
            Manga.create(url, "Title", 12345L).apply {
                thumbnail_url = "  "
                genre = "Action, Fantasy"
                description = "2018 · Korea"
                setAltTitles(listOf("Other title"))
            }
        entry.applySourceMetadata(details)
        assertEquals("https://example.org/cover.jpg", entry.thumbnail_url)
        assertEquals("Author", entry.author)
        assertEquals(listOf("Action", "Fantasy"), entry.getGenres())
        assertEquals(listOf("Other title"), entry.getAltTitles())
        assertEquals(details.description, entry.description)
    }

    @Test
    fun explicitSourceTakesPriorityOverUrl() {
        assertFalse(isDex(12345L, url))
        SourceManager.possibleIds.forEach { assertTrue(isDex(it, "/legacy")) }
    }

    @Test
    fun unsetSourceRequiresMangaDexTitlePath() {
        assertTrue(isDex(SourceManager.UNSET_SOURCE, url))
        assertTrue(isDex(SourceManager.UNSET_SOURCE, url.replace("title", "manga")))
        assertFalse(isDex(SourceManager.UNSET_SOURCE, "/title/123"))
        assertFalse(isDex(SourceManager.UNSET_SOURCE, "https://example.org$url"))
    }
}
