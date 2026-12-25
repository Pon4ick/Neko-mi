package org.nekomanga.mi.alternatives

import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.presentation.screens.browse.DEX

class SameProviderSearchTest {
    private val current =
        Candidate("MangaLib", "/manga/1--shingeki-no-kyojin", "Attack on Titan", "", 100)
    private val key =
        DiscoveryKey(
            owner = 1,
            source = 17,
            url = current.url,
            metadata = current.metadata,
            sessions = emptySet(),
            settings = AlternativeSettings(),
            dexLanguages = emptySet(),
            ratings = emptySet(),
            ownerProvider = current.source,
        )
    private val uuid = "a96676e5-8ae2-425e-b549-7f15dd34a6d8"
    private val otherUuid = "d8514851-11a1-44ba-9ecd-fc4e41b25752"
    private val dex = key.metadata.copy(identifiers = mapOf("md" to uuid))
    private val edition = dex.copy(identifiers = mapOf("md" to otherUuid))

    @Test
    fun mangaLibExcludesOnlyCurrentEntryAndKeepsDistinctAttackOnTitanAndOtherProvider() {
        val alternative =
            Candidate("MangaLib", "/manga/2--attack-on-titan", "Attack on Titan", "", 92)
        val other = current.copy(source = "OtherCatalog")
        val results = listOf(current, alternative, other)
        val expected = listOf(alternative, other)
        assertTrue(TitleMatcher.score(key.metadata, alternative.metadata) >= 90)
        assertEquals(expected, key.alternatives(results))
        val cache = DiscoveryCache()
        cache.write(key, DiscoveryPage(results, 2, 0))
        assertEquals(expected, cache.read(key)?.items)
        assertEquals(expected, cache.fallback(key))
        val rebound = key.copy(ownerProvider = other.source)
        assertNull(cache.read(rebound))
        assertEquals(listOf(current, alternative), rebound.alternatives(results))
    }

    @Test
    fun mangaDexExcludesUuidAcrossLegacyAndCanonicalPathsOnlyOnDex() {
        val owner = key.copy(ownerProvider = DEX, url = "/title/$uuid", metadata = dex)
        val legacy = current.copy(source = DEX, url = "/manga/${uuid.uppercase()}/")
        val distinct = legacy.copy(url = "/title/$otherUuid")
        val external = legacy.copy(source = current.source)
        assertTrue(owner.isCurrent(DEX, owner.url))
        assertEquals(
            listOf(distinct, external),
            owner.alternatives(listOf(legacy, distinct, external)),
        )
    }

    @Test
    fun distinctDexEntriesRequireConfidenceWhileCrossProviderIdsRetainTheirMeaning() {
        assertEquals(0, TitleMatcher.score(dex, dex, distinctDexEntries = true))
        assertTrue(TitleMatcher.score(dex, edition, distinctDexEntries = true) in 90..99)
        assertEquals(100, TitleMatcher.score(dex, dex))
        assertEquals(0, TitleMatcher.score(dex, edition))
        val typo = edition.copy(titles = listOf("Attack on Titen"))
        assertEquals(0, TitleMatcher.score(dex, typo, distinctDexEntries = true))
        assertTrue(TitleMatcher.score(key.metadata, typo) in 75..89)
    }

    @Test
    fun trackerEvidenceCannotOverrideSelfExclusionAndConflictsStillBlockDistinctEditions() {
        val owner = dex.copy(identifiers = dex.identifiers + ("mal" to "23390"))
        val verified = edition.copy(identifiers = edition.identifiers + ("MyAnimeList" to "23390"))
        val conflict = edition.copy(identifiers = edition.identifiers + ("mal" to "999"))
        assertEquals(0, TitleMatcher.score(owner, owner, distinctDexEntries = true))
        assertEquals(100, TitleMatcher.score(owner, verified, distinctDexEntries = true))
        assertEquals(0, TitleMatcher.score(owner, conflict, distinctDexEntries = true))
    }
}
