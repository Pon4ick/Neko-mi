package org.nekomanga.data.extensions

import android.app.Application
import androidx.room.withTransaction
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.model.SManga
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.mi.sources.SourceResolver
import org.nekomanga.mi.storage.SourceBinding
import org.nekomanga.mi.storage.SourceBindings
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun isDex(id: Long, url: String) = SourceResolver.isMangaDex(id, url)

internal fun Manga.applySourceMetadata(details: SManga) {
    fun String?.present() = this?.takeIf { it.isNotBlank() }
    description = details.description.present() ?: description
    author = details.author.present() ?: author
    artist = details.artist.present() ?: artist
    genre = details.genre.present() ?: genre
    thumbnail_url = details.thumbnail_url.present() ?: thumbnail_url
    if (details.status != SManga.UNKNOWN) status = details.status
    // Only host models guarantee Neko's additional fields.
    if (details is Manga) {
        alt_titles = details.alt_titles.present() ?: alt_titles
        rating = details.rating.present() ?: rating
        users = details.users.present() ?: users
        lang_flag = details.lang_flag.present() ?: lang_flag
    }
}

internal class SourceInstances {
    private data class Loaded(val version: String, val generation: Long, val source: Source)

    private val cached = ConcurrentHashMap<Long, Loaded>()
    private val generations = ConcurrentHashMap<Long, MutableStateFlow<Long>>()

    fun generation(id: Long): StateFlow<Long> = generations.getOrPut(id) { MutableStateFlow(0L) }

    // WebView can change a session even when it returns RESULT_CANCELED. Never wait for APK loading
    // on the UI thread.
    fun invalidate(id: Long) {
        generations.getOrPut(id) { MutableStateFlow(0L) }.update { it + 1 }
        cached.remove(id)
    }

    @Synchronized
    fun get(id: Long, version: String, load: () -> Source?): Source? {
        val generation = generation(id).value
        cached[id]
            ?.takeIf { it.version == version && it.generation == generation }
            ?.let {
                return it.source
            }
        cached.remove(id)
        val loaded = Loaded(version, generation, load() ?: return null)
        cached[id] = loaded
        if (generation(id).value != generation) {
            cached.remove(id, loaded)
            return null
        }
        return loaded.source
    }
}

internal class SignerChange(val previous: String) : IllegalStateException()

internal object ExtensionTitles {
    private val context by lazy { Injekt.get<Application>() }
    private val options by lazy { SourceOptions(context) }
    private val instances = SourceInstances()

    fun generation(id: Long) = instances.generation(id)

    fun invalidate(id: Long) = instances.invalidate(id)

    suspend fun afterWebView(id: Long) =
        withContext(Dispatchers.IO) {
            SourceSessions.serialized(id) {
                SourceSessions.changed(id)
                instances.invalidate(id)
            }
        }

    fun label(id: Long) = options.name(id) ?: id.toString()

    fun key(id: Long) = options.key(id)

    // Recheck installation, trust and enablement before reusing a loaded source.
    fun resolve(id: Long): Source? = options.key(id)?.let { resolve(id, it) }

    fun resolve(id: Long, key: String): Source? {
        if (key in options.disabled) return null
        return try {
            val installer = ExtensionInstaller(context)
            val entry =
                installer.installed(key.substringBefore(':')).takeIf { it.sourceKey(id) == key }
                    ?: return null
            if (!ExtensionTrust(context).allows(entry)) return null
            instances.get(id, entry.installKey.toString()) {
                installer.discover(entry).singleOrNull { it.id == id }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    suspend fun open(
        source: Source,
        manga: SManga,
        key: String,
        previousKey: String? = null,
    ): Long {
        require(
            manga.url.isNotBlank() &&
                source.id != SourceManager.UNSET_SOURCE &&
                source.id !in SourceManager.possibleIds,
        )
        val installer = ExtensionInstaller(context)
        val trust = ExtensionTrust(context)
        require(
            key !in options.disabled &&
                installer.installed(key.substringBefore(':')).let {
                    it.sourceKey(source.id) == key && trust.allows(it)
                },
        )
        val database = Injekt.get<AppDatabase>()
        val repository = Injekt.get<MangaRepository>()
        val binding = SourceBinding(source.id, key, source.name)
        return SourceSessions.serialized(source.id) {
            val previous = database.sourceBindings().find(source.id)?.sourceKey
            val replacing = previous != null && previous != key
            if (replacing) {
                require(
                    previous != null &&
                        previous.substringBefore(':') == key.substringBefore(':') &&
                        previous !in options.disabled,
                )
                if (previousKey == null) throw SignerChange(previous)
                require(previousKey == previous && resolve(source.id, key) != null)
            }
            val titleId = database.withTransaction {
                database.sourceBindings().bind(binding, previousKey)
                val existing = repository.getMangaByUrlAndSource(manga.url, source.id)
                if (existing != null) {
                    if (
                        existing.thumbnail_url.isNullOrBlank() &&
                            !manga.thumbnail_url.isNullOrBlank()
                    ) {
                        existing.thumbnail_url = manga.thumbnail_url
                        repository.updateManga(existing)
                    }
                    return@withTransaction requireNotNull(existing.id)
                }
                repository.insertManga(
                    Manga.create(manga.url, manga.title, source.id).apply {
                        applySourceMetadata(manga)
                        initialized = false
                    },
                )
            }
            SourceBindings.publish(binding)
            if (replacing) {
                SourceSessions.changed(source.id)
                instances.invalidate(source.id)
            }
            titleId
        }
    }
}
