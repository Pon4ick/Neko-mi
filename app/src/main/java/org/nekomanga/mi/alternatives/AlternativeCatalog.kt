package org.nekomanga.mi.alternatives

import android.app.Application
import android.content.Context
import com.github.michaelbull.result.getOrElse
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.handlers.SearchHandler
import eu.kanade.tachiyomi.source.online.models.dto.MangaDataDto
import eu.kanade.tachiyomi.source.online.utils.MdSort
import eu.kanade.tachiyomi.source.online.utils.MdUtil
import eu.kanade.tachiyomi.util.manga.toDisplayManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.data.extensions.sourceKey
import org.nekomanga.domain.filter.DexFilters
import org.nekomanga.domain.filter.Filter
import org.nekomanga.domain.filter.QueryType
import org.nekomanga.domain.manga.Artwork
import org.nekomanga.domain.manga.MangaContentRating
import org.nekomanga.domain.manga.SourceManga
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.mi.sources.SourceResolver
import org.nekomanga.presentation.screens.browse.BrowseSource
import org.nekomanga.presentation.screens.browse.CatalogRuntime
import org.nekomanga.presentation.screens.browse.DEX
import org.nekomanga.presentation.screens.browse.ExtensionFailures
import org.nekomanga.presentation.screens.browse.catalogPage
import org.nekomanga.presentation.screens.browse.previewIds
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal suspend fun <T> attempt(
    failure: (Throwable) -> Unit = {},
    block: suspend () -> T,
): T? =
    try {
        block()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        failure(e)
        null
    } catch (e: Exception) {
        failure(e)
        null
    } catch (e: LinkageError) {
        failure(e)
        null
    }

internal data class Candidate(
    val source: String,
    val url: String,
    val title: String,
    val cover: String,
    val score: Int,
    val previewId: Long = previewIds.decrementAndGet(),
    val releases: Releases? = null,
    val checked: Long = 0,
    val failed: Boolean = false,
    val stale: Boolean = false,
    val discovered: Long = System.currentTimeMillis(),
    val metadata: MatchMetadata = MatchMetadata(listOf(title)),
    val part: SeriesPart? = null,
    val matchedAlias: String? = null,
) {
    val key
        get() = "$source\n$url"
}

internal data class CatalogMatches(val items: List<Candidate>, val complete: Boolean) {
    fun merge(cached: List<Candidate>): List<Candidate> {
        if (complete) return items
        val fresh = items.mapTo(hashSetOf()) { it.key }
        return items + cached.filterNot { it.key in fresh }.map { it.copy(stale = true) }
    }
}

internal class AlternativeCatalog(
    private val context: Context,
    val info: AlternativeSource,
    val extension: BrowseSource?,
    private val ratings: Set<String>,
) {
    private val dex
        get() = Injekt.get<SourceManager>().mangaDex

    private fun validate() {
        check(info.key !in SourceOptions(context).disabled)
        val catalog = extension ?: return
        val identity = ExtensionInstaller(context).installed(requireNotNull(info.packageName))
        val id = catalog.source.id
        check(
            identity.sourceKey(id) == info.key &&
                identity.installKey.toString() == catalog.version &&
                ExtensionTrust(context).allows(identity) &&
                ExtensionTitles.generation(id).value == catalog.generation,
        )
    }

    private class Budget(var millis: Long = CatalogRuntime.deadline().remainingMillis())

    private suspend fun <T : Any> request(
        budget: Budget = Budget(),
        block: suspend () -> T,
    ): T? =
        attempt({ cause -> ExtensionFailures.record(info.key, cause) }) {
            CatalogRuntime.permits.withPermit {
                if (!alternativeSourcesPreference.get()) return@withPermit null
                validate()
                currentCoroutineContext().ensureActive()
                if (!alternativeSourcesPreference.get()) return@withPermit null
                // Share the configured network budget across aliases, excluding queue and local
                // work.
                val deadline = CatalogRuntime.deadline()
                val start = System.nanoTime()
                val result = withTimeoutOrNull(budget.millis) { withContext(deadline) { block() } }
                budget.millis -= (System.nanoTime() - start) / 1_000_000L
                if (result == null) ExtensionFailures.record(info.key)
                result
            }
        }

    private suspend fun knownTitles(items: List<SManga>): Map<String, MatchMetadata> {
        if (items.isEmpty()) return emptyMap()
        val id = extension?.source?.id ?: dex.id
        val db = Injekt.get<AppDatabase>()
        if (extension != null && db.sourceBindings().find(id)?.sourceKey != info.key)
            return emptyMap()
        val urls = items.map { it.url }.toSet()
        return Injekt.get<MangaRepository>()
            .getMangaByUrls(urls.toList())
            .filter {
                it.url in urls &&
                    if (extension == null) SourceResolver.supportsDexAccount(it)
                    else it.source == id
            }
            .groupBy { it.url }
            .mapNotNull { (url, rows) ->
                rows.singleOrNull()?.let { url to it.matchMetadata(extension == null) }
            }
            .toMap()
    }

    private fun score(key: DiscoveryKey, path: String, metadata: MatchMetadata): Int {
        if (key.isCurrent(info.key, path)) return 0
        return TitleMatcher.score(
            key.metadata,
            metadata,
            distinctDexEntries = key.ownerProvider == DEX && info.key == DEX,
        )
    }

    fun seriesEnabled(key: DiscoveryKey) = key.settings.partsFor(info, key.ownerProvider)

    suspend fun search(
        key: DiscoveryKey,
        extraAlias: String? = null,
        publish: (List<Candidate>) -> Unit = {},
    ): CatalogMatches {
        val original = key.metadata.withAlias(extraAlias)
        val series = if (seriesEnabled(key)) SeriesIndex(original) else null
        val queries =
            extraAlias?.let { listOf(it) }
                ?: original.searchPlan(
                    key.settings.queryLanguages(info, key.ownerProvider),
                    series != null,
                )
        val parts = linkedMapOf<String, Candidate>()
        val matches = mutableMapOf<String, Candidate>()
        val budget = Budget()
        val complete =
            attempt({ cause -> ExtensionFailures.record(info.key, cause) }) {
                for (query in queries) {
                    var response = emptyMap<String, MangaDataDto>()
                    val items =
                        request(budget) {
                            if (extension == null) {
                                val filters =
                                    DexFilters(
                                        query = Filter.Query(query, QueryType.Title),
                                        contentRatings =
                                            MangaContentRating.getOrdered().map {
                                                Filter.ContentRating(it, it.key in ratings)
                                            },
                                    )
                                // BrowseRepository persists the entire page. Only persist a
                                // selected result
                                // here.
                                Injekt.get<SearchHandler>()
                                    .search(1, filters) { page ->
                                        response = page.data.associateBy { it.id }
                                    }
                                    .getOrElse { error("MangaDex") }
                                    .sourceManga
                                    .map {
                                        Manga.create(it.url, it.title, dex.id).apply {
                                            thumbnail_url = it.currentThumbnail
                                        }
                                    }
                            } else {
                                requireNotNull(extension.source.catalogPage(1, query, MdSort.Best))
                                    .mangas
                            }
                        } ?: return@attempt false
                    // The current entry must not satisfy the confidence cutoff or consume a slot.
                    val page =
                        items
                            .asSequence()
                            .filterNot { key.isCurrent(info.key, it.url) }
                            .take(50)
                            .toList()
                    val known = attempt { knownTitles(page) }.orEmpty()
                    for (item in page) {
                        currentCoroutineContext().ensureActive()
                        if (item.url.isBlank() || item.title.isBlank()) continue
                        val metadata =
                            (response[MdUtil.getMangaUUID(item.url)]?.discoveryMetadata(item.title)
                                    ?: item.matchMetadata(extension == null))
                                .withFallback(known[item.url])
                        val score = score(key.copy(metadata = original), item.url, metadata)
                        if (score < 75) {
                            if (series != null && item.url !in matches && parts.size < 32) {
                                val part = series.classify(metadata, key.settings) ?: continue
                                parts[item.url] =
                                    Candidate(
                                        info.key,
                                        item.url,
                                        item.title,
                                        item.thumbnail_url.orEmpty(),
                                        0,
                                        part = part,
                                    )
                            }
                            continue
                        }
                        if (score <= (matches[item.url]?.score ?: 0)) continue
                        parts.remove(item.url)
                        matches[item.url] =
                            Candidate(
                                info.key,
                                item.url,
                                item.title,
                                item.thumbnail_url.orEmpty(),
                                score,
                                metadata = metadata,
                                matchedAlias = extraAlias,
                            )
                    }
                    if (matches.isNotEmpty() || parts.isNotEmpty())
                        publish(
                            matches.values.sortedByDescending { it.score }.take(4) + parts.values,
                        )
                    if (
                        matches.values.any { it.score >= 90 } &&
                            (series == null ||
                                parts.isNotEmpty() ||
                                queries.getOrNull(1) != installment(queries.first())?.stem ||
                                query != queries.first())
                    )
                        break
                }
                true
            }
        val ranked = matches.values.sortedByDescending { it.score }
        val results =
            (if (key.settings.alternativesFor(info)) ranked.take(4) else emptyList()) + parts.values
        if (extension == null && series != null && complete == true && !CatalogRuntime.saving) {
            val id =
                if (key.ownerProvider == DEX) MdUtil.getMangaUUID(key.url)
                else ranked.uniqueDexMatch()?.identifiers?.get("md")
            if (!id.isNullOrBlank()) {
                val seen = results.mapTo(hashSetOf()) { MdUtil.getMangaUUID(it.url) }
                val related = request(budget) { series.dexSeries(id, key, seen) }
                return CatalogMatches(results + related.orEmpty(), related != null)
            }
        }
        return CatalogMatches(results, complete == true)
    }

    private fun Candidate.model() =
        Manga.create(url, title, extension?.source?.id ?: dex.id).also {
            it.thumbnail_url = cover
        }

    suspend fun enrich(item: Candidate, key: DiscoveryKey): Candidate {
        val details =
            request {
                val model = item.model()
                if (extension == null) {
                    dex.getMangaDetails(MdUtil.getMangaUUID(model.url), false)
                        .getOrElse { error("MangaDex") }
                        .first
                } else extension.source.getMangaUpdate(model, emptyList(), true, false).manga()
            } ?: return item
        return item.copy(
            score =
                score(
                    key.copy(metadata = key.metadata.withAlias(item.matchedAlias)),
                    item.url,
                    details.matchMetadata(extension == null).withFallback(item.metadata),
                ),
            cover = details.thumbnail_url?.takeIf { it.isNotBlank() } ?: item.cover,
        )
    }

    suspend fun compare(item: Candidate, key: DiscoveryKey): Candidate {
        val updated = request {
            val model = item.model()
            val details: SManga?
            val releases: Releases
            if (extension == null) {
                val pair =
                    dex.fetchMangaAndChapterDetails(model, false).getOrElse {
                        error("MangaDex")
                    }
                details = pair.sManga
                releases =
                    pair.sChapters.releases(
                        if (key.settings.languages.isEmpty()) info.languages
                        else info.languages.intersect(key.settings.languages),
                        dex = true,
                    )
            } else {
                val update = extension.source.getMangaUpdate(model, emptyList(), true, true)
                details = attempt { update.manga() }
                releases = update.chapters().releases(manga = model)
            }
            val score =
                if (details == null) item.score
                else {
                    val metadata =
                        details.matchMetadata(extension == null).withFallback(item.metadata)
                    score(
                        key.copy(metadata = key.metadata.withAlias(item.matchedAlias)),
                        item.url,
                        metadata,
                    )
                }
            item.copy(
                score = score,
                releases = releases,
                failed = false,
                cover = details?.thumbnail_url?.takeIf { it.isNotBlank() } ?: item.cover,
            )
        }
        return (updated ?: item.copy(failed = true)).copy(checked = System.nanoTime())
    }

    fun artwork(item: Candidate) =
        Artwork(
            mangaId = item.previewId,
            cover = item.cover,
            originalCover = item.cover,
            extensionSource = extension?.source as? HttpSource,
        )

    suspend fun resolve(item: Candidate): Long {
        validate()
        currentCoroutineContext().ensureActive()
        check(alternativeSourcesPreference.get())
        return if (extension == null) {
            check(item.source == DEX)
            SourceManga(item.cover, item.url, item.title)
                .toDisplayManga(Injekt.get<MangaRepository>(), dex.id)
                .mangaId
        } else ExtensionTitles.open(extension.source, item.model(), info.key)
    }
}

internal fun catalogs(
    context: Context,
    installed: List<BrowseSource>,
    preferences: MangaDexPreferences,
): List<AlternativeCatalog> {
    val ratings = preferences.visibleContentRatings().get()
    val dexLanguages = MdUtil.getLangsToShow(preferences).toSet()
    val disabled = SourceOptions(context).disabled
    return buildList {
        if (DEX !in disabled)
            add(
                AlternativeCatalog(
                    context,
                    AlternativeSource(DEX, DEX, dexLanguages, null),
                    null,
                    ratings,
                ),
            )
        for (entry in installed) {
            if (
                entry.key in disabled ||
                    entry.source.id == SourceManager.UNSET_SOURCE ||
                    entry.source.id in SourceManager.possibleIds
            )
                continue
            val info =
                AlternativeSource(
                    entry.key,
                    entry.source.name,
                    setOf(entry.source.lang),
                    entry.key.substringBefore(':'),
                )
            add(AlternativeCatalog(context, info, entry, ratings))
        }
    }
}

// A saved migration target must still belong to the same installed, trusted provider.
internal suspend fun alternativeAvailable(mangaId: Long, providerKey: String): Boolean =
    withContext(Dispatchers.IO) {
        attempt {
            if (!alternativeSourcesPreference.get()) return@attempt false
            val app = Injekt.get<Application>()
            val db = Injekt.get<AppDatabase>()
            val title = db.mangaDao().getMangaById(mangaId) ?: return@attempt false
            val options = SourceOptions(app)
            if (SourceResolver.isMangaDex(title.source, title.url))
                return@attempt providerKey == DEX && DEX !in options.disabled
            val key = db.sourceBindings().find(title.source)?.sourceKey ?: return@attempt false
            if (key != providerKey || key in options.disabled) return@attempt false
            val installer = ExtensionInstaller(app)
            val identity = installer.installed(key.substringBefore(':'))
            identity.sourceKey(title.source) == key &&
                ExtensionTrust(app).allows(identity) &&
                installer.discover(identity).singleOrNull { it.id == title.source } != null
        } == true
    }
