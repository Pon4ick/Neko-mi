package org.nekomanga.mi.alternatives

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.mi.sources.CatalogSession

class DiscoveryCacheTest {
    private val cache = DiscoveryCache()
    private val session = CatalogSession("provider", "1", 1)
    private val key =
        DiscoveryKey(
            1,
            2,
            "/title",
            MatchMetadata(listOf("Winter Garden")),
            setOf(session),
            AlternativeSettings(),
            setOf("en"),
            setOf("safe"),
        )
    private val item = Candidate(session.key, "/match", "Winter Garden", "", 92)

    @Test
    fun successEmptyPartialAndTotalFailureExpireAtDistinctBoundaries() {
        fun checkExpiry(page: DiscoveryPage, minutes: Long) {
            cache.write(key, page)
            val deadline = page.created + TimeUnit.MINUTES.toNanos(minutes)
            assertEquals(page, cache.read(key, deadline - 1))
            assertNull(cache.read(key, deadline))
            assertNull(cache.read(key, page.created - 1))
        }
        checkExpiry(DiscoveryPage(listOf(item), 2, 0), 720)
        checkExpiry(DiscoveryPage(emptyList(), 2, 0), 60)
        checkExpiry(DiscoveryPage(listOf(item), 2, 1), 5)
        checkExpiry(DiscoveryPage(emptyList(), 2, 2), 5)
    }

    @Test
    fun changesToOwnerSessionMetadataOrFiltersInvalidateResultsAndFallback() {
        cache.write(key, DiscoveryPage(listOf(item), 1, 0))
        for (changed in
            listOf(
                key.copy(owner = 3),
                key.copy(source = 4),
                key.copy(url = "/other"),
                key.copy(metadata = key.metadata.copy(year = 2020)),
                key.copy(sessions = setOf(session.copy(generation = 2))),
                key.copy(sessions = setOf(session.copy(version = "2"))),
                key.copy(settings = AlternativeSettings(languages = setOf("ru"))),
                key.copy(eligible = emptySet()),
                key.copy(dexLanguages = setOf("ja")),
                key.copy(ratings = emptySet()),
            )) {
            assertNull(cache.read(changed))
            assertTrue(cache.fallback(changed).isEmpty())
        }
        assertEquals(listOf(item), cache.fallback(key))
    }

    @Test
    fun incompleteSearchKeepsOnlyMissingRecentRowsAndSuccessfulEmptyClearsThem() {
        val missing = item.copy(url = "/missing")
        val expired =
            item.copy(url = "/expired", discovered = item.discovered - TimeUnit.HOURS.toMillis(13))
        cache.write(key, DiscoveryPage(listOf(item, missing, expired), 1, 0))
        val cached = cache.fallback(key)
        val fresh = item.copy(score = 99)
        val partial = CatalogMatches(listOf(fresh), false).merge(cached)
        assertEquals(listOf(fresh, missing.copy(stale = true)), partial)
        assertEquals(
            listOf(item.copy(stale = true), missing.copy(stale = true)),
            CatalogMatches(emptyList(), false).merge(cached),
        )
        assertTrue(CatalogMatches(emptyList(), true).merge(cached).isEmpty())
        assertTrue(CatalogMatches(emptyList(), false).merge(emptyList()).isEmpty())
    }

    @Test
    fun lateComparisonCannotReplaceRefreshedCandidate() {
        val fresh = item.copy(previewId = -99, score = 98)
        cache.write(key, DiscoveryPage(listOf(fresh), 1, 0))
        cache.replace(key, item, item.copy(score = 0))
        assertEquals(listOf(fresh), cache.read(key)?.items)
        cache.replace(key, fresh, fresh.copy(score = 74))
        assertTrue(cache.read(key)!!.items.isEmpty())
    }

    @Test
    fun concurrentComparisonsShareReleasesButKeepScreenIdentity() = runTest {
        val gate = CompletableDeferred<Unit>()
        val result = item.copy(releases = Releases(1, listOf(7f), 100))
        val other = item.copy(previewId = -101, stale = true, discovered = 123)
        val first =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.compare(key, item) {
                    gate.await()
                    result
                }
            }
        val second =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.compare(key, other) { error("Duplicate comparison") }
            }
        gate.complete(Unit)
        assertEquals(result, first.await())
        assertEquals(other.copy(releases = result.releases), second.await())
    }

    @Test
    fun cancelledLeaderLetsWaitingScreenRetryAndReleasesKey() = runTest {
        val leader =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.compare(key, item) { awaitCancellation() }
            }
        val retry = item.copy(score = 95)
        val waiting =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.compare(key, item) { retry }
            }
        assertFalse(waiting.isCompleted)
        leader.cancelAndJoin()
        assertEquals(retry, waiting.await())
        assertEquals(item, cache.compare(key, item) { item })
    }
}
