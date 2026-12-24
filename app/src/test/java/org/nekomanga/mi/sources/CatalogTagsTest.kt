package org.nekomanga.mi.sources

import androidx.compose.ui.state.ToggleableState.Indeterminate
import androidx.compose.ui.state.ToggleableState.Off
import androidx.compose.ui.state.ToggleableState.On
import eu.kanade.tachiyomi.source.model.Filter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.domain.filter.DexFilters

class CatalogTagsTest {
    @Test
    fun pastedTagsKeepSpacesAndUnfinishedText() {
        assertEquals(
            listOf("Slice of Life", "Action") to "dra",
            splitTags("Slice of Life, Action,action\r\ndra"),
        )
    }

    @Test
    fun typedAndStandardUseTheSameIdentity() {
        val filters = DexFilters(contentRatings = emptyList())
        val first = filters.changeTags(mapOf("action" to On, "My tag" to On))
        val next =
            filters
                .copy(tags = first.standard, customTags = first.custom)
                .changeTags(mapOf("Action" to Indeterminate, "my TAG" to Off))
        assertEquals(Indeterminate, next.standard.single { it.tag.prettyPrint == "Action" }.state)
        assertTrue(next.custom.isEmpty())
    }

    @Test
    fun unsupportedExclusionDoesNotApplyPartialSearch() {
        val tri = object : Filter.TriState("Романтика") {}
        val check = object : Filter.CheckBox("Drama") {}
        val tags =
            CatalogTags(listOf(object : Filter.Group<Filter<*>>("Жанры", listOf(tri, check)) {}))
        assertFalse(tags.applyToSource(mapOf("романтика" to On, "Drama" to Indeterminate)))
        assertEquals(0, tri.state)
        assertTrue(tags.applyToSource(mapOf("романтика" to Indeterminate, "Drama" to On)))
        assertEquals(2, tri.state)
        assertTrue(check.state)
    }

    @Test
    fun freeTextRequiresExplicitTagField() {
        val title = object : Filter.Text("Title") {}
        val tag = object : Filter.Text("Tags") {}
        assertFalse(CatalogTags(listOf(title)).applyToSource(mapOf("Fantasy" to On)))
        assertTrue(CatalogTags(listOf(title, tag)).applyToSource(mapOf("Fantasy" to On)))
        assertEquals("Fantasy", tag.state)
        assertEquals("", title.state)
    }
}
