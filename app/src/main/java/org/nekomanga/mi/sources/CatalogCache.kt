package org.nekomanga.mi.sources

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class CatalogSession(val key: String, val version: String, val generation: Long)

/** Share successful loads without making a caller's job own other callers. */
internal class CatalogCache<K, V : Any>(private val capacity: Int) {
    private data class Entry<V>(val value: V, val time: Long = System.nanoTime())

    private class Gate(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val values = LinkedHashMap<Pair<CatalogSession, K>, Entry<V>>()
    private val gates = mutableMapOf<Pair<CatalogSession, K>, Gate>()

    fun clear(source: String?) =
        synchronized(values) {
            values.keys.removeAll { source == null || it.first.key == source }
            // Detach running loads. They cannot write through a replacement gate.
            gates.keys.removeAll { source == null || it.first.key == source }
        }

    suspend fun get(session: CatalogSession, item: K, lifetime: Long, load: suspend () -> V?): V? {
        currentCoroutineContext().ensureActive()
        if (lifetime <= 0) return load()
        val key = session to item
        val gate = synchronized(values) { gates.getOrPut(key) { Gate() }.also { it.users++ } }
        try {
            return gate.mutex.withLock {
                synchronized(values) {
                    val hit = values[key].takeIf { gates[key] === gate }
                    if (hit != null && System.nanoTime() - hit.time < lifetime) return hit.value
                }
                val result = load() ?: return null
                currentCoroutineContext().ensureActive()
                synchronized(values) {
                    if (gates[key] !== gate) return result
                    values[key] = Entry(result)
                    if (values.size > capacity) values.remove(values.keys.first())
                }
                result
            }
        } finally {
            synchronized(values) {
                if (--gate.users == 0 && gates[key] === gate) gates.remove(key)
            }
        }
    }
}
