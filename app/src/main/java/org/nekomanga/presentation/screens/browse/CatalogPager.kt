package org.nekomanga.presentation.screens.browse

import eu.kanade.tachiyomi.util.CatalogDeadline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal data class CatalogPage<T>(val more: Boolean, val items: List<T>)

internal data class CatalogProgress(
    val busy: Boolean,
    val ready: Boolean,
    val failed: Set<String>,
    val unsupported: Set<String>,
)

/** A cursor advances only when its page commits. Null means the requested order is unavailable. */
internal class CatalogPager<T>(
    private val scope: CoroutineScope,
    private val permits: Semaphore,
    keys: Set<String>,
    private val identity: (T) -> String,
    private val load: suspend (String, Int) -> CatalogPage<T>?,
    private val publish: (List<T>, CatalogProgress) -> Unit,
) {
    private enum class Status {
        Ready,
        Failed,
        Unsupported,
        Done,
    }

    private class Cursor {
        var page = 1
        var status = Status.Ready
        val seen = hashSetOf<String>()
    }

    private data class Batch<T>(val next: Int, val status: Status, val items: List<T> = emptyList())

    private val cursors = keys.associateWith { Cursor() }
    private val lock = Mutex()

    private fun progress(loading: Set<String> = emptySet()) =
        CatalogProgress(
            loading.isNotEmpty(),
            cursors.any { (key, cursor) -> key !in loading && cursor.status == Status.Ready },
            cursors.filterValues { it.status == Status.Failed }.keys - loading,
            cursors.filterValues { it.status == Status.Unsupported }.keys,
        )

    fun request(retry: Boolean = false, deadline: CatalogDeadline = CatalogDeadline()): Job =
        scope.launch(deadline) {
            if (!lock.tryLock()) return@launch
            try {
                val pending = cursors.filterValues {
                    it.status == if (retry) Status.Failed else Status.Ready
                }
                if (pending.isEmpty()) return@launch
                publish(emptyList(), progress(pending.keys))
                // Stage only new items. A cancelled sibling must not consume another source's page.
                val batches =
                    pending
                        .map { (key, cursor) ->
                            async { cursor to fetch(key, cursor, deadline) }
                        }
                        .awaitAll()
                ensureActive()
                val items = batches.flatMap { (cursor, batch) ->
                    cursor.page = batch.next
                    cursor.status = batch.status
                    batch.items.mapTo(cursor.seen, identity)
                    batch.items
                }
                publish(items, progress())
            } catch (e: CancellationException) {
                if (scope.isActive) publish(emptyList(), progress())
                throw e
            } finally {
                lock.unlock()
            }
        }

    private suspend fun fetch(key: String, cursor: Cursor, deadline: CatalogDeadline): Batch<T> {
        var number = cursor.page
        repeat(3) {
            var failure: Throwable? = null
            val result =
                try {
                    withTimeoutOrNull(deadline.remainingMillis()) {
                        permits.withPermit { Result.success(load(key, number)) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    null
                } catch (e: LinkageError) {
                    failure = e
                    null
                }
            currentCoroutineContext().ensureActive()
            if (result == null) {
                if (key != DEX) ExtensionFailures.record(key, failure)
                return Batch(number, Status.Failed)
            }
            val page = result.getOrNull() ?: return Batch(number, Status.Unsupported)
            number++
            val fresh = page.items.distinctBy(identity).filterNot { identity(it) in cursor.seen }
            if (!page.more) return Batch(number, Status.Done, fresh)
            if (fresh.isNotEmpty()) return Batch(number, Status.Ready, fresh)
        }
        return Batch(number, Status.Failed)
    }
}
