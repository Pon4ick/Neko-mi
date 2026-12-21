package org.nekomanga.mi.sources

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogCacheTest {
    private val cache = CatalogCache<String, Int>(4)
    private val source = CatalogSession("a", "1", 0)
    private val ttl = 60_000_000_000L

    @Test
    fun identicalUrlsAreSeparateAcrossAccountsPackagesAndSources() = runBlocking {
        val sessions =
            listOf(
                source,
                source.copy(generation = 1),
                source.copy(version = "2"),
                source.copy(key = "b"),
            )
        sessions.forEachIndexed { index, session ->
            assertEquals(index, cache.get(session, "/same", ttl) { index })
        }
        cache.clear("a")
        assertEquals(3, cache.get(sessions.last(), "/same", ttl) { error("unrelated source") })
        assertEquals(4, cache.get(source, "/same", ttl) { 4 })
    }

    @Test
    fun clearDuringLoadPreventsLateOverwrite() = runBlocking {
        val release = CompletableDeferred<Int>()
        val pending =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.get(source, "page", ttl) { release.await() }
            }
        cache.clear("a")
        assertEquals(2, cache.get(source, "page", ttl) { 2 })
        release.complete(1)
        pending.await()
        assertEquals(2, cache.get(source, "page", ttl) { error("lost fresh value") })
    }

    @Test
    fun overlappingHomeAndCollectionShareOneSuccessfulRequest() = runBlocking {
        var calls = 0
        val release = CompletableDeferred<Int>()
        val requests =
            List(2) {
                async(start = CoroutineStart.UNDISPATCHED) {
                    cache.get(source, "page", ttl) {
                        calls++
                        release.await()
                    }
                }
            }
        release.complete(42)
        assertEquals(listOf(42, 42), requests.map { it.await() })
        assertEquals(1, calls)
    }

    @Test
    fun cancelledOwnerDoesNotCancelWaitingScreen() = runBlocking {
        val first =
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.get(source, "page", ttl) { awaitCancellation() }
            }
        val other =
            async(start = CoroutineStart.UNDISPATCHED) { cache.get(source, "page", ttl) { 2 } }
        first.cancelAndJoin()
        assertEquals(2, other.await())
    }
}
