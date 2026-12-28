package org.nekomanga.mi.alternatives

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.tachiyomi.source.model.isMergedChapter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.repository.ChapterRepository
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.mi.health.Reading
import org.nekomanga.mi.health.SourceHealth
import org.nekomanga.mi.health.Status
import org.nekomanga.mi.linking.sourceName
import org.nekomanga.mi.sources.ChapterVisibility
import org.nekomanga.mi.sources.SourceResolver
import org.nekomanga.presentation.screens.browse.CatalogRuntime
import org.nekomanga.presentation.screens.browse.DEX
import org.nekomanga.presentation.screens.browse.activeCatalogs
import org.nekomanga.presentation.screens.browse.cacheSession
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private val cache = DiscoveryCache()
private val slots = Semaphore(4)

private data class Owner(
    val source: Long,
    val url: String,
    val metadata: MatchMetadata,
    val name: String,
    val dex: Boolean,
)

internal fun Context.discoveryOptions() =
    getSharedPreferences("mi_alternatives", Context.MODE_PRIVATE)

private fun Context.observeOptions() = callbackFlow {
    val options = discoveryOptions()
    val sources = getSharedPreferences("extension_sources", Context.MODE_PRIVATE)
    val trust = getSharedPreferences("extension_trust", Context.MODE_PRIVATE)
    fun emitOptions() {
        trySend(options.discoverySettings())
    }
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (prefs !== sources || key == "disabled" || key == null) emitOptions()
    }
    val stores = listOf(options, sources, trust)
    stores.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
    emitOptions()
    awaitClose { stores.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) } }
}
    .conflate()

private fun Map<String, Reading>.recent(key: String) =
    get(key)?.takeIf {
        System.currentTimeMillis() - it.checked in 0 until TimeUnit.HOURS.toMillis(24)
    }

private fun Reading?.priority() =
    when {
        this == null || status == Status.UNMEASURED || status == Status.UNSUPPORTED -> 1
        status.available -> 0
        else -> 2
    }

private data class Progress(
    val loading: Boolean = true,
    val comparing: Set<String> = emptySet(),
    val initial: Set<String> = emptySet(),
)

private class Session(
    val scope: CoroutineScope,
    val key: DiscoveryKey,
    val catalogs: Map<String, AlternativeCatalog>,
) {
    val page = MutableStateFlow(DiscoveryPage(emptyList(), 0, 0))
    val progress = MutableStateFlow(Progress())

    suspend fun discover(force: Boolean, readings: Map<String, Reading>) {
        cache.serialized(key) {
            val hit = if (force) null else cache.read(key)
            if (hit != null) {
                page.value = hit
            } else {
                val fallback = cache.fallback(key).groupBy { it.source }
                val ordered =
                    catalogs.values.sortedWith(
                        compareBy<AlternativeCatalog> {
                                readings.recent(it.info.key).priority()
                            }
                            .thenBy { readings.recent(it.info.key)?.ms ?: Long.MAX_VALUE },
                    )
                coroutineScope {
                    val dexAliases =
                        if (
                            key.settings.showAlternatives &&
                                key.settings.dexAliases &&
                                key.ownerProvider != DEX &&
                                DEX in catalogs &&
                                !CatalogRuntime.saving
                        )
                            CompletableDeferred<MatchMetadata?>()
                        else null
                    for (catalog in ordered.sortedByDescending { it.info.key == DEX }) launch {
                        var found = slots.withPermit {
                            catalog.search(key) { partial ->
                                page.update { old ->
                                    old.copy(
                                        items =
                                            old.items.appendResults(
                                                partial.filter { it.part != null },
                                                rejected = old.rejected,
                                            ),
                                    )
                                }
                            }
                        }
                        if (catalog.info.key == DEX)
                            dexAliases?.complete(found.items.uniqueDexMatch())
                        else if (
                            dexAliases != null &&
                                key.settings.alternativesFor(catalog.info) &&
                                found.complete &&
                                found.items.none { it.part == null } &&
                                catalog.info.key != key.ownerProvider
                        ) {
                            val previous =
                                key.metadata.searchPlan(
                                    catalog.info.languages,
                                    catalog.seriesEnabled(key),
                                )
                            if (previous.size < 3) {
                                val alias =
                                    dexAliases.await()?.retryAlias(previous, catalog.info.languages)
                                if (alias != null) {
                                    val extra = slots.withPermit { catalog.search(key, alias) }
                                    found =
                                        CatalogMatches(
                                            found.items.appendResults(extra.items),
                                            extra.complete,
                                        )
                                }
                            }
                        }
                        val rows = found.merge(fallback[catalog.info.key].orEmpty())
                        page.update { old ->
                            DiscoveryPage(
                                old.items.appendResults(rows, catalog.info.key, old.rejected),
                                old.done + 1,
                                old.failed + if (found.complete) 0 else 1,
                                rejected = old.rejected,
                            )
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (key.settings.showAlternatives && !CatalogRuntime.saving) enrichShortTitles()
                if (alternativeSourcesPreference.get()) {
                    synchronized(this@Session) { cache.write(key, page.value) }
                }
            }
        }
        if (!key.settings.showAlternatives) {
            progress.update { it.copy(loading = false) }
            return
        }
        if (!CatalogRuntime.saving)
            page.value.items
                .filter { !it.stale && it.score >= 90 }
                .sortedByDescending { it.score }
                .distinctBy { it.source }
                .take(3)
                .forEach { compare(it.key, false) }
        progress.update { it.copy(loading = false) }
    }

    @Synchronized
    private fun reviewed(item: Candidate, result: Candidate) {
        val previous = page.getAndUpdate { it.reviewed(item, result) }
        val cached =
            if (result.score < 75) previous.items.firstOrNull { it.key == item.key } else item
        if (cached != null) cache.replace(key, cached, result)
    }

    private suspend fun enrichShortTitles() = coroutineScope {
        val short =
            page.value.items
                .filter {
                    it.part == null &&
                        !it.stale &&
                        it.score < 90 &&
                        it.title.count(Char::isLetterOrDigit) in 1..4
                }
                .sortedByDescending { it.score }
                .distinctBy { it.source }
                .take(2)
        for (item in short) launch {
            val enriched =
                slots.withPermit {
                    attempt { catalogs.getValue(item.source).enrich(item, key) }
                } ?: return@launch
            currentCoroutineContext().ensureActive()
            reviewed(item, enriched)
        }
    }

    fun compare(id: String, force: Boolean) {
        val item = page.value.items.firstOrNull { it.key == id && it.part == null } ?: return
        val ttl = if (item.failed) 5L else 180L
        if (
            !force &&
                item.checked != 0L &&
                System.nanoTime() - item.checked in 0 until TimeUnit.MINUTES.toNanos(ttl)
        )
            return
        val previous = progress.getAndUpdate {
            it.copy(
                comparing = it.comparing + id,
                initial = if (force) it.initial else it.initial + id,
            )
        }
        if (id in previous.comparing) return
        scope.launch {
            try {
                val updated =
                    cache.compare(key, item) {
                        slots.withPermit {
                            catalogs.getValue(item.source).compare(item, key)
                        }
                    }
                currentCoroutineContext().ensureActive()
                reviewed(item, updated)
            } finally {
                progress.update {
                    it.copy(comparing = it.comparing - id, initial = it.initial - id)
                }
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class AlternativesViewModel(
    private val mangaId: Long,
    private val app: Application = Injekt.get(),
    private val manga: MangaRepository = Injekt.get(),
    private val chapters: ChapterRepository = Injekt.get(),
    private val dex: MangaDexPreferences = Injekt.get(),
) : ViewModel() {
    private val reload = MutableStateFlow(AtomicBoolean(false))
    @Volatile private var session: Session? = null

    private val owner =
        manga
            .observeMangaById(mangaId)
            .map { row ->
                row?.let {
                    Owner(
                        it.source,
                        it.url,
                        it.matchMetadata(SourceResolver.supportsDexAccount(it)),
                        it.sourceName(),
                        SourceResolver.supportsDexAccount(it),
                    )
                }
            }
            .distinctUntilChanged()

    private val current =
        chapters
            .observeChaptersForManga(mangaId)
            .map { list ->
                val title = manga.getMangaById(mangaId) ?: return@map null
                list
                    .filter { !it.isMergedChapter() && ChapterVisibility.visible(title, it) }
                    .releases(dex = SourceResolver.supportsDexAccount(title), manga = title)
                    .summary()
            }
            .distinctUntilChanged()

    private val discovery =
        combine(
                owner,
                app.observeOptions(),
                reload,
                dex.enabledChapterLanguages()
                    .changes()
                    .onStart { emit(dex.enabledChapterLanguages().get()) }
                    .distinctUntilChanged(),
                dex.visibleContentRatings()
                    .changes()
                    .onStart { emit(dex.visibleContentRatings().get()) }
                    .distinctUntilChanged(),
            ) { title, settings, request, _, _ ->
                // Consume before any suspension. Settings changes and resubscription replay the
                // token.
                Triple(title, settings, request.getAndSet(false))
            }
            .flatMapLatest { (title, settings, force) ->
                channelFlow {
                    if (!settings.showAlternatives && !settings.series) {
                        send(AlternativesState(settings = settings, loading = false))
                        return@channelFlow
                    }
                    val scopeSettings = settings.searchScope(force)
                    if (title == null || title.metadata.titles.isEmpty()) {
                        send(AlternativesState(settings = settings, loading = false, error = true))
                        return@channelFlow
                    }
                    if (!force)
                        send(
                            AlternativesState(
                                settings = settings,
                                currentName = title.name,
                            ),
                        )
                    delay(if (force) 0 else 250)
                    if (!alternativeSourcesPreference.get()) return@channelFlow
                    val installed = app.activeCatalogs(emptyList())
                    val available = catalogs(app, installed, dex)
                    val all = available.map { it.info }
                    val ownerProvider =
                        if (title.dex) DEX
                        else
                            Injekt.get<AppDatabase>().sourceBindings().find(title.source)?.sourceKey
                    val eligible =
                        available
                            .filter { catalog ->
                                val info = catalog.info
                                // A matching numeric ID alone does not authorize another signer.
                                (scopeSettings.alternativesFor(info) ||
                                    scopeSettings.partsFor(info, ownerProvider)) &&
                                    (catalog.extension?.source?.id != title.source ||
                                        info.key == ownerProvider)
                            }
                            .associateBy { it.info.key }
                    val base =
                        AlternativesState(
                            settings,
                            all,
                            title.name,
                            total = eligible.size,
                            loading = false,
                        )
                    for (entry in installed) launch {
                        ExtensionTitles.generation(entry.source.id).first { it != entry.generation }
                        rescan()
                    }
                    val key =
                        DiscoveryKey(
                            mangaId,
                            title.source,
                            title.url,
                            title.metadata,
                            available.mapNotNull { it.extension?.cacheSession }.toSet(),
                            scopeSettings,
                            dex.enabledChapterLanguages().get(),
                            dex.visibleContentRatings().get(),
                            eligible.keys.toSet(),
                            ownerProvider,
                        )
                    val active = Session(this, key, eligible)
                    if (force)
                        active.page.value = DiscoveryPage(cache.read(key)?.items.orEmpty(), 0, 0)
                    if (!force && !settings.autoSearch) {
                        val saved = cache.read(key)
                        if (saved == null) {
                            current.collect { send(base.copy(current = it)) }
                            return@channelFlow
                        }
                        active.page.value = saved
                        active.progress.value = Progress(loading = false)
                    }
                    session = active
                    val health = SourceHealth.monitor(app).state
                    if (force || settings.autoSearch)
                        launch { active.discover(force, health.value.readings) }
                    try {
                        combine(
                                active.page,
                                active.progress,
                                current.onStart { emit(null) },
                                health,
                            ) { page, progress, local, monitor ->
                                val (loading, comparing) = progress
                                fun display(item: Candidate): Alternative {
                                    val catalog = eligible.getValue(item.source)
                                    return Alternative(
                                        item.key,
                                        catalog.info.copy(
                                            languages =
                                                item.releases?.languages.orEmpty().ifEmpty {
                                                    if (catalog.extension == null) emptySet()
                                                    else catalog.info.languages
                                                },
                                        ),
                                        item.title,
                                        catalog.artwork(item),
                                        item.score,
                                        item.releases?.summary(local?.latest),
                                        monitor.readings.recent(item.source)?.takeUnless {
                                            !it.status.available && it.checked < item.discovered
                                        },
                                        item.key in comparing,
                                        item.failed,
                                        item.stale,
                                        confirmedLanguages = item.releases?.languages.orEmpty(),
                                        sameProvider = item.source == ownerProvider,
                                        part = item.part,
                                    )
                                }
                                val rows =
                                    if (settings.showAlternatives)
                                        page.items
                                            .filter {
                                                it.readyForDisplay(loading, progress.initial)
                                            }
                                            .map(::display)
                                    else emptyList()
                                val parts =
                                    page.items
                                        .filter { it.part != null }
                                        .seriesCards(ownerProvider)
                                        .map(::display)
                                base.copy(
                                    current = local,
                                    parts = parts,
                                    results = rows,
                                    done = page.done,
                                    failed = page.failed,
                                    searched = true,
                                    loading =
                                        loading ||
                                            (rows.isEmpty() && progress.initial.isNotEmpty()),
                                    manualRefresh = force,
                                    error =
                                        page.items.none { !it.stale } &&
                                            eligible.isNotEmpty() &&
                                            page.failed == eligible.size,
                                )
                            }
                            .collect { send(it) }
                    } finally {
                        if (session === active) session = null
                    }
                }
                    .catch { cause ->
                        if (
                            cause is CancellationException ||
                                cause !is Exception && cause !is LinkageError
                        )
                            throw cause
                        emit(AlternativesState(settings = settings, loading = false, error = true))
                    }
            }

    // Cancel the entire session on disable, even during the rotation grace period.
    val state: StateFlow<AlternativesState> =
        alternativeSourcesPreference
            .changes()
            .distinctUntilChanged()
            .flatMapLatest { enabled ->
                if (enabled) discovery
                else {
                    reload.value.getAndSet(false)
                    flowOf(AlternativesState(loading = false))
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                // Wait for persisted visibility before showing loading cards.
                AlternativesState(
                    settings = AlternativeSettings(showAlternatives = false, series = false),
                ),
            )

    fun refresh() {
        if (!alternativeSourcesPreference.get()) return
        reload.value = AtomicBoolean(true)
    }

    fun rescan() {
        if (!alternativeSourcesPreference.get()) return
        reload.value = AtomicBoolean(false)
    }

    fun compare(item: Alternative) {
        if (alternativeSourcesPreference.get()) session?.compare(item.key, true)
    }

    suspend fun resolve(item: Alternative): Long? =
        withContext(Dispatchers.IO) {
            if (!alternativeSourcesPreference.get()) return@withContext null
            val active = session?.takeIf { it.scope.isActive } ?: return@withContext null
            val row =
                active.page.value.items.firstOrNull { it.key == item.key }
                    ?: return@withContext null
            val work =
                active.scope.async {
                    if (alternativeSourcesPreference.get())
                        attempt { active.catalogs.getValue(row.source).resolve(row) }
                    else null
                }
            try {
                work.await()?.takeIf { alternativeSourcesPreference.get() && session === active }
            } finally {
                work.cancel()
            }
        }
}
