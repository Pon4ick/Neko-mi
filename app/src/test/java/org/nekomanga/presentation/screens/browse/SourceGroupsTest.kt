package org.nekomanga.presentation.screens.browse

import eu.kanade.tachiyomi.source.online.HttpSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.sourceKey

class SourceGroupsTest {
    private class Catalog(
        override val id: Long,
        override val name: String,
        override val lang: String,
    ) : HttpSource()

    private val factory = ExtensionIdentity("factory", 1, "1.0", "signed")
    private val other = factory.copy(id = "other")
    private val english = SourceRow(factory, Catalog(10, "Atlas", "en"), removable = true)
    private val russian = SourceRow(factory, Catalog(20, "Atlas", "ru"), removable = true)
    private val independent = SourceRow(other, Catalog(10, "beta", "EN"), removable = true)
    private val rows = listOf(russian, independent, english)

    @Test
    fun localCatalogKeepsSameNamedPackagesAndDoesNotRequireRepositoryMetadata() {
        val first = factory.copy(id = "eu.kanade.tachiyomi.extension.ru.atlas", name = "Atlas")
        val second = other.copy(id = "org.example.atlas", name = "Atlas")
        val entries = localCatalog(listOf(first, second))
        assertEquals(listOf(first.id, second.id), entries.map { it.id })
        assertEquals(listOf("ru", "und"), entries.map { it.language })
        assertTrue(entries.all { it.remote == null })
    }

    @Test
    fun onlyTheOriginalInstallationBelongsToTheRepository() {
        val entry = factory.copy(firstInstallTime = 100L)
        val saved = mapOf(entry.originKey to "https://example.org/index.min.json")
        val updated = entry.copy(code = 2, version = "2.0")
        val packages = listOf(updated, other)
        val origins = installedOrigins(packages, saved)
        assertEquals(saved.getValue(entry.originKey), origins[updated.id])
        assertEquals(listOf(other.id), localCatalog(packages, origins).map { it.id })
        assertTrue(installedOrigins(listOf(entry.copy(firstInstallTime = 200L)), saved).isEmpty())
        assertTrue(installedOrigins(listOf(entry.copy(signer = "different")), saved).isEmpty())
        assertEquals(2, localCatalog(packages, origins.filterValues { it !in saved.values }).size)
    }

    @Test
    fun nameAndLanguageCombineWithoutChangingGroupOrder() {
        val all = rows.groups("", null, emptySet())
        assertEquals(listOf("en", "ru"), all.keys.toList())
        assertEquals(listOf(english, independent), all["en"])
        assertEquals(mapOf("ru" to listOf(russian)), rows.groups(" ATl ", "ru", emptySet()))
        assertTrue(rows.groups("beta", "ru", emptySet()).isEmpty())
    }

    @Test
    fun disablingSurvivesUpdateAndDoesNotHideOtherPackagesOrLanguages() {
        val disabled = setOf(factory.copy(code = 2, version = "2.0").sourceKey(10))
        assertEquals(listOf(independent, russian), rows.groups("", null, disabled).values.flatten())
        assertEquals(listOf(english), rows.groups("atlas", "en", emptySet())["en"])
    }

    @Test
    fun removalIncludesHiddenSiblingsButNeverAnotherPackageOrReplacement() {
        val visible = rows.groups("atlas", "en", setOf(russian.key)).getValue("en").single()
        assertEquals(setOf(english, russian), rows.removalTargets(visible.entry).toSet())
        assertTrue(rows.removalTargets(factory.copy(signer = "new")).isEmpty())
        assertTrue(listOf(english.copy(removable = false)).removalTargets(factory).isEmpty())
    }
}
