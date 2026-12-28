package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.source.online.utils.MdUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.nekomanga.mi.sources.CatalogSession
import org.nekomanga.presentation.screens.browse.DEX

internal data class DiscoveryKey(
    val owner: Long,
    val source: Long,
    val url: String,
    val metadata: MatchMetadata,
    val sessions: Set<CatalogSession>,
    val settings: AlternativeSettings,
    val dexLanguages: Set<String>,
    val ratings: Set<String>,
    val eligible: Set<String> = sessions.mapTo(mutableSetOf()) { it.key },
    val ownerProvider: String? = null,
) {
    fun isCurrent(provider: String, path: String): Boolean {
        if (ownerProvider != provider) return false
        if (provider != DEX) return path == url
        return MdUtil.getMangaUUID(path).equals(MdUtil.getMangaUUID(url), ignoreCase = true)
    }

    fun alternatives(items: List<Candidate>) = items.filterNot { isCurrent(it.source, it.url) }
}

// Keep already checked cards visible during refresh, but don't flash a provisional match
// while its initial detail check can still reject it.
internal fun Candidate.readyForDisplay(discovering: Boolean, comparing: Set<String>): Boolean {
    if (part != null) return false
    if (stale || checked != 0L) return true
    if (key in comparing) return false
    return !discovering || (score < 90 && title.count(Char::isLetterOrDigit) > 4)
}

internal data class DiscoveryPage(
    val items: List<Candidate>,
    val done: Int,
    val failed: Int,
    val created: Long = System.nanoTime(),
    val rejected: Set<String> = emptySet(),
) {
    fun reviewed(previous: Candidate, next: Candidate): DiscoveryPage =
        if (next.score < 75) {
            copy(
                items = items.filterNot { it.key == previous.key },
                rejected = rejected + previous.key,
            )
        } else copy(items = items.replace(previous, next))

    fun valid(now: Long): Boolean {
        val minutes =
            when {
                failed > 0 -> 5L
                items.isEmpty() -> 60L
                else -> 720L
            }
        return now - created in 0 until TimeUnit.MINUTES.toNanos(minutes)
    }
}

// Keep only value snapshots. Holding extension objects here would pin obsolete APK class loaders.
internal class DiscoveryCache(private val capacity: Int = 48) {
    private val entries = LinkedHashMap<DiscoveryKey, DiscoveryPage>(capacity, 0.75f, true)
    private val locks = Array(64) { Mutex() }
    private val comparisons =
        ConcurrentHashMap<Pair<DiscoveryKey, String>, CompletableDeferred<Candidate?>>()

    suspend fun compare(
        key: DiscoveryKey,
        item: Candidate,
        load: suspend () -> Candidate,
    ): Candidate {
        val id = key to item.key
        while (true) {
            currentCoroutineContext().ensureActive()
            val pending = CompletableDeferred<Candidate?>()
            val existing = comparisons.putIfAbsent(id, pending)
            if (existing != null) {
                val shared = existing.await() ?: continue
                return shared.copy(
                    previewId = item.previewId,
                    stale = item.stale,
                    discovered = item.discovered,
                )
            }
            try {
                val result = load()
                currentCoroutineContext().ensureActive()
                pending.complete(result)
                return result
            } finally {
                comparisons.remove(id, pending)
                // A cancelled leader must not cancel another screen's comparison.
                pending.complete(null)
            }
        }
    }

    suspend fun <T> serialized(key: DiscoveryKey, block: suspend () -> T): T =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock { block() }

    @Synchronized
    fun read(key: DiscoveryKey, now: Long = System.nanoTime()): DiscoveryPage? =
        entries[key]?.takeIf { it.valid(now) }

    @Synchronized
    fun fallback(key: DiscoveryKey): List<Candidate> {
        val now = System.currentTimeMillis()
        return entries[key]?.items.orEmpty().filter {
            now - it.discovered in 0 until TimeUnit.HOURS.toMillis(12)
        }
    }

    @Synchronized
    fun write(key: DiscoveryKey, value: DiscoveryPage) {
        entries[key] = value.copy(items = key.alternatives(value.items), rejected = emptySet())
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun replace(key: DiscoveryKey, previous: Candidate, next: Candidate) {
        val page = entries[key] ?: return
        if (previous in page.items)
            entries[key] = page.copy(items = page.items.replace(previous, next))
    }
}

internal fun List<Candidate>.replace(previous: Candidate, next: Candidate) = map {
    if (it == previous) next else it
}
    .filter { it.part != null || it.score >= 75 }

// Keep the first published position. Only a final answer can remove earlier rows for a source.
internal fun List<Candidate>.appendResults(
    incoming: List<Candidate>,
    completedSource: String? = null,
    rejected: Set<String> = emptySet(),
): List<Candidate> {
    val pending = incoming.filterNot { it.key in rejected }.associateByTo(linkedMapOf()) { it.key }
    return buildList {
        for (old in this@appendResults) {
            if (old.key in rejected) continue
            val next = pending.remove(old.key)
            when {
                next == null -> if (old.source != completedSource) add(old)
                next.previewId == old.previewId && old.checked > next.checked ->
                    add(old.copy(stale = next.stale))
                else -> add(next)
            }
        }
        addAll(pending.values)
    }
}
