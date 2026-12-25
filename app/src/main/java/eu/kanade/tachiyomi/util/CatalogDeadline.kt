package eu.kanade.tachiyomi.util

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.currentCoroutineContext

/** All sources, queue waits and empty-page retries share one page budget. */
internal class CatalogDeadline(private val total: Long = 5000L, val chapterMillis: Long = 3000L) :
    AbstractCoroutineContextElement(Key) {
    private val start = TimeSource.Monotonic.markNow()

    fun remainingMillis(): Long = (total - start.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L)

    companion object Key : CoroutineContext.Key<CatalogDeadline> {
        // Leave time to publish the catalog even if optional chapter metadata is slow.
        suspend fun chapterBudgetMillis(): Long {
            val deadline = currentCoroutineContext()[Key] ?: return 3000L
            return (deadline.remainingMillis() - 150L).coerceIn(0L, deadline.chapterMillis)
        }
    }
}
