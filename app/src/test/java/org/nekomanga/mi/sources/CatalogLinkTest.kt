package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.model.Filter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.presentation.screens.browse.matchesQuery

class CatalogLinkTest {
    @Test
    fun onlyRouteToTheMatchingCatalog() {
        val host = checkNotNull(CatalogLink.host("https://www.Example.org/title/1?ref=x"))
        assertTrue(CatalogLink.matches(host, "https://example.org"))
        assertFalse(CatalogLink.matches(host, "https://example.org.other.net"))
        assertNull(CatalogLink.host("https://example.org@other.net/title/1"))
        assertNull(CatalogLink.host("http://example.org/title/1"))
        assertNull(CatalogLink.host("https://example.org:8080/title/1"))
    }

    @Test
    fun nativeFiltersMatchNestedTagsAndCustomSortLabels() {
        val genre = object : Filter.TriState("Романтика") {}
        val group = object : Filter.Group<Filter<*>>("Genres", listOf(genre)) {}
        val sort = object : Filter.Sort("Sort", arrayOf("Views", "Chapters")) {}
        assertTrue(group.matchesQuery("МАНТ"))
        assertFalse(group.matchesQuery("Views"))
        assertTrue(sort.matchesQuery("chap"))
    }

    @Test
    fun webtoonGapsRequireAnUntaggedDexTitle() {
        val dex = SourceManager.possibleIds.first()
        assertTrue(SourceResolver.useWebtoonMargins(dex, "/title/a", false))
        assertFalse(SourceResolver.useWebtoonMargins(dex, "/title/a", true))
        assertFalse(SourceResolver.useWebtoonMargins(12345L, "/manga/a", false))
    }
}
