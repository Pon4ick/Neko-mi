package org.nekomanga.data.extensions

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.nekomanga.domain.manga.MangaItem
import org.nekomanga.mi.compatibility.SourceCompatibility
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class ChapterAccess(
    val login: SourceError? = null,
    val hidden: Set<Long> = emptySet(),
    val downloadsOnly: Boolean = false,
) {
    fun allows(id: Long, downloaded: Boolean) = downloaded || (!downloadsOnly && id !in hidden)

    companion object {
        fun fromList(error: SourceError, empty: Boolean, omitted: () -> Set<Long>): ChapterAccess {
            val denied = denied(error)
            if (empty && denied != null) return denied
            return ChapterAccess(login = denied?.login, hidden = omitted())
        }

        fun denied(error: SourceError): ChapterAccess? =
            when (error) {
                SourceError.SignIn,
                SourceError.WebLogin -> ChapterAccess(login = error, downloadsOnly = true)
                else -> null
            }
    }
}

// Keep visibility separate from chapter ownership, progress and backup data.
internal object SourceSessions {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    suspend fun <T> serialized(id: Long, block: suspend () -> T): T =
        locks.getOrPut(id) { Mutex() }.withLock { block() }

    private val context by lazy { Injekt.get<Application>() }
    private val prefs by lazy {
        context.getSharedPreferences("source_access", Context.MODE_PRIVATE)
    }

    @Synchronized
    fun changed(id: Long) {
        SourceCompatibility.afterWebView(context, id, ExtensionTitles.key(id))
        prefs.edit { putLong("session:$id", version(id) + 1) }
    }

    fun version(id: Long) = prefs.getLong("session:$id", 0L)

    private val MangaItem.key
        get() = "$source:$id:${url.hashCode()}"

    fun stale(item: MangaItem) = prefs.getLong("checked:${item.key}", 0L) != version(item.source)

    val revisions = MutableStateFlow(0L)
    private val cache = LinkedHashMap<String, ChapterAccess>(16, 0.75f, true)

    fun read(item: MangaItem): ChapterAccess = read(item.source, item.id, item.url)

    @Synchronized
    fun read(source: Long, id: Long, url: String): ChapterAccess {
        val key = "$source:$id:${url.hashCode()}"
        cache[key]?.let {
            return it
        }
        val flags = prefs.getStringSet("access:$key", null) ?: return ChapterAccess()
        val login = SourceError.entries.firstOrNull { it.name in flags }
        return ChapterAccess(
                login,
                flags.mapNotNullTo(mutableSetOf()) { it.toLongOrNull() },
                "downloadsOnly" in flags,
            )
            .also {
                cache[key] = it
                if (cache.size > 512) cache.remove(cache.keys.first())
            }
    }

    @Synchronized
    fun save(item: MangaItem, session: Long, access: ChapterAccess) {
        if (version(item.source) != session) return
        val previous = read(item)
        val flags = access.hidden.mapTo(mutableSetOf()) { it.toString() }
        access.login?.let { flags.add(it.name) }
        if (access.downloadsOnly) flags.add("downloadsOnly")
        prefs.edit {
            if (session != 0L) putLong("checked:${item.key}", session)
            if (flags.isEmpty()) remove("access:${item.key}")
            else putStringSet("access:${item.key}", flags)
        }
        cache.remove(item.key)
        if (previous != access) revisions.update { it + 1 }
    }
}
