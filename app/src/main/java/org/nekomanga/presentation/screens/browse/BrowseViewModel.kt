package org.nekomanga.presentation.screens.browse

import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import eu.kanade.tachiyomi.data.database.models.BrowseFilterImpl
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.ui.source.latest.DisplayScreenType
import eu.kanade.tachiyomi.util.category.CategoryUtil
import eu.kanade.tachiyomi.util.manga.filterVisibility
import eu.kanade.tachiyomi.util.manga.resyncDisplayManga
import eu.kanade.tachiyomi.util.manga.resyncHomePageManga
import eu.kanade.tachiyomi.util.manga.updateVisibility
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.launchIO
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.nekomanga.R
import org.nekomanga.core.preferences.observeAndUpdate
import org.nekomanga.core.security.SecurityPreferences
import org.nekomanga.data.database.repository.BrowseFilterRepository
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.data.repository.BrowseRepository
import org.nekomanga.domain.browse.BrowseHomeSection
import org.nekomanga.domain.category.CategoryItem
import org.nekomanga.domain.details.MangaDetailsPreferences
import org.nekomanga.domain.filter.DexFilters
import org.nekomanga.domain.filter.Filter
import org.nekomanga.domain.filter.QueryType
import org.nekomanga.domain.library.LibraryPreferences
import org.nekomanga.domain.manga.MangaContentRating
import org.nekomanga.domain.network.message
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.logging.TimberKt
import org.nekomanga.mi.integration.retainFailedRows
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.screens.library.LibraryDisplayMode
import org.nekomanga.usecases.category.CategoryUseCases
import org.nekomanga.usecases.filter.CalculateDexFilterUseCase
import org.nekomanga.usecases.manga.MangaUseCases
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

class BrowseViewModel : ViewModel() {
    private val browseRepository: BrowseRepository = Injekt.get()
    val preferences: PreferencesHelper = Injekt.get()
    private val libraryPreferences: LibraryPreferences = Injekt.get()
    private val mangaDetailsPreferences: MangaDetailsPreferences = Injekt.get()
    private val mangaDexPreferences: MangaDexPreferences = Injekt.get()
    val securityPreferences: SecurityPreferences = Injekt.get()

    private val categoryUseCases: CategoryUseCases by injectLazy()

    val browseFilterRepository: BrowseFilterRepository = Injekt.get()

    private val mangaRepository: MangaRepository = Injekt.get()

    private val mangaUseCases: MangaUseCases by injectLazy()
    private val calculateDexFilter: CalculateDexFilterUseCase by injectLazy()

    private val _browseScreenState =
        MutableStateFlow(
            BrowseScreenState(
                showSource = preferences.showBrowseSourceBadges().get(),
                multipleSources = SourceOptions(preferences.context).hasEnabledCatalog(),
                isList = preferences.browseAsList().get(),
                libraryEntryVisibility = preferences.browseDisplayMode().get(),
                outlineCovers = libraryPreferences.outlineOnCovers().get(),
                dynamicCovers = mangaDetailsPreferences.dynamicCovers().get(),
                isComfortableGrid =
                    libraryPreferences.layout().get() != LibraryDisplayMode.CompactGrid,
                rawColumnCount = libraryPreferences.gridSize().get(),
                filters = createInitialDexFilter(""),
                defaultContentRatings = mangaDexPreferences.visibleContentRatings().get().toSet(),
                screenType = BrowseScreenType.Homepage,
            ),
        )
    val browseScreenState: StateFlow<BrowseScreenState> = _browseScreenState.asStateFlow()

    private data class RawSavedFilter(
        val entity: BrowseFilterImpl,
        val parsedFilters: DexFilters?,
    )

    private val _rawSavedFilters = MutableStateFlow<List<RawSavedFilter>>(emptyList())

    private val _deepLinkManga = MutableStateFlow<Long?>(null)
    val deepLinkMangaFlow = _deepLinkManga.asStateFlow()

    private val _navigateEvent = Channel<NavigationEvent>(Channel.BUFFERED)
    val navigateEvent = _navigateEvent.receiveAsFlow()

    fun initCatalog(key: String) {
        if (_browseScreenState.value.deepLinkHandled) return
        _browseScreenState.update { it.copy(deepLinkHandled = true) }
        refreshSources(key)
    }

    fun initSearch(titleQuery: String) {
        if (_browseScreenState.value.deepLinkHandled) return
        _browseScreenState.update {
            it.copy(deepLinkHandled = true, filters = createInitialDexFilter(titleQuery))
        }
        getSearchPage()
    }

    private fun createInitialDexFilter(incomingQuery: String): DexFilters {
        val enabledContentRatings = mangaDexPreferences.visibleContentRatings().get()
        val contentRatings =
            MangaContentRating.getOrdered()
                .map { Filter.ContentRating(it, enabledContentRatings.contains(it.key)) }
                .toList()

        return DexFilters(
            query = Filter.Query(incomingQuery, QueryType.Title),
            contentRatings = contentRatings,
            contentRatingVisible = mangaDexPreferences.showContentRatingFilter().get(),
        )
    }

    private val permits
        get() = Semaphore(CatalogRuntime.parallel)

    private var pageJob: Job? = null
    private var discovery: Job? = null
    private var installed = emptyList<BrowseSource>()
    private var active = emptyMap<String, BrowseSource>()
    private var session: BrowseSession? = null
    private var initialized = false
    private var applied = emptySet<String>()
    private var appliedFilters: DexFilters? = null

    @Volatile private var homePreviews = ConcurrentHashMap<Long, Preview>()

    internal fun preview(id: Long) = session?.previews?.get(id) ?: homePreviews[id]

    fun catalog(key: String) = active[key]?.source

    fun editNative(key: String, values: Bundle) {
        _browseScreenState.update { it.copy(nativeFilters = it.nativeFilters + (key to values)) }
    }

    fun selectSources(keys: Set<String>) {
        _browseScreenState.update { it.copy(selection = keys) }
    }

    fun refreshSources(open: String?) {
        discovery?.cancel()
        discovery = viewModelScope.launch {
            val context = preferences.context.applicationContext
            val (catalogs, disabled) =
                withContext(Dispatchers.IO) {
                    try {
                        context.activeCatalogs(installed) to SourceOptions(context).disabled
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList<BrowseSource>() to emptySet<String>()
                    }
                }
            installed = catalogs
            val previous = active
            active = catalogs.filterNot { it.key in disabled }.associateBy { it.key }
            val names = mapOf(DEX to DEX) + active.mapValues { it.value.label }
            val first = !initialized
            initialized = true
            if (previous != active) {
                homePreviews = ConcurrentHashMap()
                _browseScreenState.update { it.copy(homePageManga = emptyList()) }
            }
            _browseScreenState.update {
                it.copy(
                    sourceNames = names,
                    multipleSources = names.size > 1,
                    nativeFilters =
                        it.nativeFilters.filterKeys { key ->
                            active[key] != null && previous[key]?.version == active[key]?.version
                        },
                )
            }
            val current = browseScreenState.value
            when {
                open != null -> {
                    selectSources(setOf(open))
                    resetFilter()
                    getSearchPage()
                }
                current.screenType == BrowseScreenType.Filter && previous != active ->
                    startCatalog(appliedFilters ?: current.filters, applied)
                current.screenType == BrowseScreenType.Homepage && (first || previous != active) ->
                    getHomepage()
            }
        }
    }

    internal fun consumeLink(id: Long): Preview? {
        if (browseScreenState.value.linkResult != id) return null
        _browseScreenState.update { it.copy(linkResult = null) }
        return preview(id)
    }

    private fun stopBrowse() {
        pageJob?.cancel()
        session = null
        _browseScreenState.update {
            it.copy(
                generation = it.generation + 1,
                linkResult = null,
                failed = emptySet(),
                unsupported = emptySet(),
                localTitleOrder = false,
                pageLoading = false,
            )
        }
    }

    private fun startCatalog(
        filters: DexFilters = browseScreenState.value.filters,
        selection: Set<String> = browseScreenState.value.selection,
    ) {
        stopBrowse()
        applied = selection
        appliedFilters = filters
        val job = Job(viewModelScope.coroutineContext[Job])
        pageJob = job
        _browseScreenState.update {
            it.copy(
                initialLoading = true,
                hideFooterButton = false,
                error = null,
                endReached = true,
                screenType = BrowseScreenType.Filter,
                displayMangaHolder = DisplayMangaHolder(BrowseScreenType.Filter),
            )
        }
        session =
            BrowseSession(
                    CoroutineScope(job + Dispatchers.IO),
                    permits,
                    _browseScreenState,
                    browseRepository,
                    preferences,
                    active,
                    browseScreenState.value.copy(filters = filters, selection = selection),
                )
                .also { it.next() }
    }

    init {
        isOnline()

        refreshSources(null)
        preferences.showBrowseSourceBadges().changes().observeAndUpdate(viewModelScope) { show ->
            _browseScreenState.update { it.copy(showSource = show) }
        }

        updateBrowseFilters(_browseScreenState.value.firstLoad)
        _browseScreenState.update { it.copy(firstLoad = false) }

        combine(
                _rawSavedFilters,
                _browseScreenState.map { it.filters }.distinctUntilChanged(),
            ) { rawFilters, currentFilters ->
                rawFilters.map { raw ->
                    SavedFilterUiModel(
                        id = raw.entity.id ?: 0L,
                        name = raw.entity.name,
                        isDefault = raw.entity.default,
                        isSelected =
                            raw.parsedFilters != null && raw.parsedFilters == currentFilters,
                    )
                }
            }
            .distinctUntilChanged()
            .onEach { savedFilters ->
                _browseScreenState.update { it.copy(savedFilters = savedFilters) }
            }
            .launchIn(viewModelScope)

        viewModelScope.launchIO {
            val categories = categoryUseCases.getCategories.get()

            _browseScreenState.update {
                it.copy(
                    categories = categories,
                    promptForCategories =
                        CategoryUtil.shouldShowCategoryPrompt(libraryPreferences, categories),
                )
            }
        }
        preferences.browseAsList().changes().observeAndUpdate(viewModelScope) { isList ->
            _browseScreenState.update { state -> state.copy(isList = isList) }
        }

        preferences.useVividColorHeaders().changes().observeAndUpdate(viewModelScope) { enabled ->
            _browseScreenState.update { it.copy(useVividColorHeaders = enabled) }
        }

        securityPreferences.incognitoMode().changes().observeAndUpdate(viewModelScope) {
            _browseScreenState.update { state -> state.copy(incognitoMode = it) }
        }

        browseRepository.isLoggedInFlow().observeAndUpdate(viewModelScope) {
            _browseScreenState.update { state -> state.copy(isLoggedIn = it) }
        }

        preferences.browseDisplayMode().changes().observeAndUpdate(viewModelScope) { visibility ->
            _browseScreenState.update { it.copy(libraryEntryVisibility = visibility) }
            viewModelScope.launchIO {
                _browseScreenState.update {
                    it.copy(homePageManga = it.homePageManga.updateVisibility(preferences))
                }
            }
            viewModelScope.launchIO {
                _browseScreenState.update {
                    it.copy(
                        displayMangaHolder =
                            it.displayMangaHolder.copy(
                                filteredDisplayManga =
                                    it.displayMangaHolder.allDisplayManga
                                        .filterVisibility(preferences)
                                        .toList(),
                                groupedDisplayManga =
                                    it.displayMangaHolder.groupedDisplayManga
                                        .map { (stringRes, mangaList) ->
                                            stringRes to
                                                mangaList.updateVisibility(preferences).toList()
                                        }
                                        .toMap(),
                            ),
                    )
                }
            }
        }
    }

    fun loadNextItems() {
        session?.next()
    }

    private fun getHomepage() {
        pageJob?.cancel()
        val sources = active
        val previews = ConcurrentHashMap(homePreviews)
        homePreviews = previews
        _browseScreenState.update {
            it.copy(initialLoading = it.homePageManga.isEmpty(), error = null)
        }
        pageJob = viewModelScope.launchIO {
            if (browseScreenState.value.homePageManga.isEmpty()) {
                if (!isOnline()) return@launchIO
            } else if (!preferences.context.activeNetworkState().isOnline) return@launchIO
            val failures = ConcurrentHashMap<DisplayScreenType, Set<String>>()
            val deadline = CatalogRuntime.deadline()
            val slots = permits
            val additions = ConcurrentHashMap<DisplayScreenType, List<Entry>>()
            val jobs = collectionOrders.map { (type, sort) ->
                CatalogPager<Entry>(
                        this,
                        slots,
                        sources.keys,
                        { it.display.url },
                        { key, page ->
                            BrowseSession.entries(
                                    sources.getValue(key),
                                    page,
                                    "",
                                    sort,
                                    collection = true,
                                )
                                ?.copy(more = false)
                        },
                    ) { entries, progress ->
                        if (progress.failed.isNotEmpty()) failures[type] = progress.failed
                        if (entries.isNotEmpty()) additions[type] = entries
                    }
                    .request(deadline = deadline)
            }
            val result =
                withTimeoutOrNull(deadline.remainingMillis()) { browseRepository.getHomePage() }
            jobs.joinAll()
            ensureActive()
            var error: UiText? =
                if (result == null) UiText.StringResource(R.string.mi_catalog_timeout) else null
            val rows = mutableListOf<HomePageManga>()
            result
                ?.onOk { rows.addAll(it.toHomePageManga()) }
                ?.onErr { error = UiText.String(it.message()) }
            rows.retainFailedRows(browseScreenState.value.homePageManga, error != null, failures)
            val keys = setOf(DEX) + sources.keys
            for ((type, sort) in collectionOrders) {
                val entries = additions[type] ?: continue
                entries.forEach { entry ->
                    entry.preview?.let { previews[entry.display.mangaId] = it }
                }
                val index = rows.indexOfFirst { it.displayScreenType == type }
                val previous = rows.getOrNull(index)?.displayManga.orEmpty()
                val row =
                    HomePageManga(
                        type,
                        sort.mergeCatalogs(previous + entries.map { it.display }, keys),
                    )
                if (index < 0) rows.add(row) else rows[index] = row
            }
            val visible = rows.updateVisibility(preferences)
            previews.keys.retainAll(
                visible.flatMap { it.displayManga }.mapTo(hashSetOf()) { it.mangaId },
            )
            _browseScreenState.update { state ->
                if (homePreviews !== previews || state.screenType != BrowseScreenType.Homepage)
                    state
                else
                    state.copy(
                        homePageManga = visible,
                        error = error.takeIf { rows.isEmpty() },
                        initialLoading = false,
                    )
            }
        }
    }

    private fun getFollows(forceUpdate: Boolean) {
        pageJob = viewModelScope.launchIO {
            if (!isOnline()) return@launchIO
            if (
                forceUpdate ||
                    _browseScreenState.value.displayMangaHolder.resultType !=
                        BrowseScreenType.Follows
            ) {
                _browseScreenState.update { state -> state.copy(initialLoading = true) }
                browseRepository
                    .getFollows()
                    .onErr {
                        _browseScreenState.update { state ->
                            state.copy(error = UiText.String(it.message()), initialLoading = false)
                        }
                    }
                    .onOk {
                        val groupedManga =
                            it.updateVisibility(preferences)
                                .groupBy { manga -> manga.displayTextRes!! }
                                .map { entry ->
                                    entry.key to
                                        entry.value
                                            .map { manga -> manga.copy(displayTextRes = null) }
                                            .toList()
                                }
                                .toMap()
                                .toMap()

                        _browseScreenState.update { state ->
                            state.copy(
                                displayMangaHolder =
                                    DisplayMangaHolder(
                                        resultType = BrowseScreenType.Follows,
                                        allDisplayManga =
                                            it.distinctBy { manga -> manga.url }.toList(),
                                        filteredDisplayManga =
                                            it.filterVisibility(preferences).toList(),
                                        groupedDisplayManga = groupedManga,
                                    ),
                                initialLoading = false,
                            )
                        }
                    }
            }
        }
    }

    fun retry() {
        when (browseScreenState.value.screenType) {
            BrowseScreenType.Homepage -> {
                CatalogRuntime.clear()
                getHomepage()
            }
            BrowseScreenType.Follows -> getFollows(true)
            else -> session?.next(true) ?: getSearchPage()
        }
    }

    fun getSearchPage() {
        if (
            browseScreenState.value.filters.queryMode != QueryType.Title &&
                browseScreenState.value.selection.let { it.isNotEmpty() && DEX !in it }
        )
            return
        viewModelScope.launch {

            // If no new search is provided, we use the existing filters in state
            val currentMode = browseScreenState.value.filters.queryMode
            val currentQuery = browseScreenState.value.filters.query.text

            when (currentMode) {
                QueryType.Author -> {
                    _navigateEvent.send(
                        NavigationEvent.NavigateToDisplay(
                            DisplayScreenType.AuthorByName(UiText.String(currentQuery)),
                        ),
                    )
                }

                QueryType.Group -> {
                    _navigateEvent.send(
                        NavigationEvent.NavigateToDisplay(
                            DisplayScreenType.GroupByName(UiText.String(currentQuery)),
                        ),
                    )
                }

                QueryType.List -> {
                    _navigateEvent.send(
                        NavigationEvent.NavigateToDisplay(
                            DisplayScreenType.List(
                                title = UiText.String(""),
                                listUUID = currentQuery,
                            ),
                        ),
                    )
                }

                else -> {
                    startCatalog()
                }
            }
        }
    }

    fun otherClick(uuid: String) {}

    fun onDeepLinkMangaHandled() {
        _deepLinkManga.value = null
    }

    fun randomManga() {
        viewModelScope.launchIO {
            _browseScreenState.update { it.copy(initialLoading = true) }
            browseRepository
                .getRandomManga()
                .onErr { error ->
                    _browseScreenState.update {
                        it.copy(initialLoading = false, error = UiText.String(error.message()))
                    }
                }
                .onOk { displayManga ->
                    _browseScreenState.update { it.copy(initialLoading = false) }
                    _deepLinkManga.value = displayManga.mangaId
                }
        }
    }

    fun toggleFavorite(mangaId: Long, categoryItems: List<CategoryItem>) {
        viewModelScope.launchIO {
            val isFavorite =
                mangaUseCases.toggleMangaFavorite(
                    mangaId = mangaId,
                    categoryItems = categoryItems,
                    categoriesProvider = { _browseScreenState.value.categories },
                ) ?: return@launchIO

            updateDisplayManga(mangaId, isFavorite)
        }
    }

    private fun updateDisplayManga(mangaId: Long, favorite: Boolean) {
        val isVisible =
            when (preferences.browseDisplayMode().get() % 3) {
                LibraryEntryVisibility.SHOW_IN_LIBRARY -> favorite
                LibraryEntryVisibility.SHOW_NOT_IN_LIBRARY -> !favorite
                else -> true
            }
        viewModelScope.launchIO {
            _browseScreenState.update {
                val updatedHomePage =
                    it.homePageManga
                        .map { homePageManga ->
                            val list = homePageManga.displayManga
                            val index = list.indexOfFirst { manga -> manga.mangaId == mangaId }
                            if (index == -1) homePageManga
                            else
                                homePageManga.copy(
                                    displayManga =
                                        buildList {
                                            addAll(list)
                                            set(
                                                index,
                                                list[index].copy(
                                                    inLibrary = favorite,
                                                    isVisible = isVisible,
                                                ),
                                            )
                                        },
                                )
                        }
                        .toList()
                val list = it.displayMangaHolder.allDisplayManga
                val index = list.indexOfFirst { it.mangaId == mangaId }
                if (index == -1) it.copy(homePageManga = updatedHomePage)
                else {
                    val tempList = buildList {
                        addAll(list)
                        set(index, list[index].copy(inLibrary = favorite, isVisible = isVisible))
                    }
                    it.copy(
                        homePageManga = updatedHomePage,
                        displayMangaHolder =
                            it.displayMangaHolder.copy(
                                allDisplayManga = tempList,
                                filteredDisplayManga = tempList.filterVisibility(preferences),
                                groupedDisplayManga =
                                    it.displayMangaHolder.groupedDisplayManga.mapValues { (_, list)
                                        ->
                                        val index = list.indexOfFirst { manga ->
                                            manga.mangaId == mangaId
                                        }
                                        if (index == -1) list
                                        else
                                            buildList {
                                                addAll(list)
                                                set(
                                                    index,
                                                    list[index].copy(
                                                        inLibrary = favorite,
                                                        isVisible = isVisible,
                                                    ),
                                                )
                                            }
                                    },
                            ),
                    )
                }
            }
        }
    }

    fun saveFilter(name: String) {
        viewModelScope.launchIO {
            val browseFilter =
                BrowseFilterImpl(
                    name = name,
                    dexFilters = Json.encodeToString(browseScreenState.value.filters),
                )
            browseFilterRepository.insertBrowseFilter(browseFilter)
            updateBrowseFilters()
        }
    }

    fun loadFilter(name: String) {
        viewModelScope.launchIO {
            val matching =
                _rawSavedFilters.value.firstOrNull {
                    it.entity.name.equals(name, ignoreCase = true)
                } ?: return@launchIO
            val dexFilters =
                matching.parsedFilters
                    ?: runCatching { Json.decodeFromString<DexFilters>(matching.entity.dexFilters) }
                        .onFailure { TimberKt.e(it) { "Failed to decode saved filter $name" } }
                        .getOrNull()
                    ?: return@launchIO
            _browseScreenState.update { it.copy(filters = dexFilters) }
        }
    }

    fun markFilterAsDefault(name: String, makeDefault: Boolean) {
        viewModelScope.launchIO {
            val updatedFilters =
                _rawSavedFilters.value.map { raw ->
                    val entity = raw.entity
                    if (entity.name == name) {
                        entity.copy(default = makeDefault)
                    } else {
                        entity.copy(default = false)
                    }
                }
            browseFilterRepository.insertBrowseFilters(updatedFilters)
            updateBrowseFilters()
        }
    }

    fun deleteFilter(name: String) {
        viewModelScope.launchIO {
            browseFilterRepository.deleteBrowseFilterByName(name)
            updateBrowseFilters()
        }
    }

    fun resetFilter() {
        _browseScreenState.update {
            it.copy(
                filters = createInitialDexFilter(""),
                nativeFilters = it.nativeFilters - it.selection,
            )
        }
    }

    fun filterChanged(newFilter: Filter) {
        _browseScreenState.update { it.copy(filters = calculateDexFilter(it.filters, newFilter)) }
    }

    /** Add New Category */
    fun addNewCategory(newCategory: String) {
        viewModelScope.launchIO {
            categoryUseCases.modifyCategory.addNewCategory(newCategory)
            _browseScreenState.update { it.copy(categories = categoryUseCases.getCategories.get()) }
        }
    }

    fun switchDisplayMode() {
        preferences.browseAsList().set(!browseScreenState.value.isList)
    }

    fun changeScreenType(browseScreenType: BrowseScreenType, forceUpdate: Boolean = false) {
        stopBrowse()
        _browseScreenState.update {
            it.copy(screenType = browseScreenType, error = null, initialLoading = false)
        }
        when (browseScreenType) {
            BrowseScreenType.Follows -> getFollows(forceUpdate)
            BrowseScreenType.Filter -> getSearchPage()
            BrowseScreenType.Homepage ->
                if (forceUpdate || browseScreenState.value.homePageManga.isEmpty()) getHomepage()
            else -> Unit
        }
    }

    fun switchLibraryEntryVisibility(visibility: Int) {
        preferences.browseDisplayMode().set(visibility)
    }

    private fun updateBrowseFilters(initialLoad: Boolean = false) {
        viewModelScope.launchIO {
            val rawFilters =
                browseFilterRepository.getBrowseFilters().map { entity ->
                    RawSavedFilter(
                        entity = entity,
                        parsedFilters =
                            runCatching { Json.decodeFromString<DexFilters>(entity.dexFilters) }
                                .onFailure {
                                    TimberKt.e(it) {
                                        "Failed to decode saved filter ${entity.name}"
                                    }
                                }
                                .getOrNull(),
                    )
                }
            _rawSavedFilters.value = rawFilters
            if (initialLoad) {
                rawFilters
                    .firstOrNull { it.entity.default }
                    ?.parsedFilters
                    ?.let { dexFilters ->
                        _browseScreenState.update { it.copy(filters = dexFilters) }
                    }
            }
        }
    }

    fun updateMangaForChanges() {
        if (!_browseScreenState.value.firstLoad) {
            viewModelScope.launchIO {
                val before = _browseScreenState.value.homePageManga
                val newHomePageManga =
                    before.resyncHomePageManga(mangaRepository).updateVisibility(preferences)
                _browseScreenState.update {
                    if (it.homePageManga === before) it.copy(homePageManga = newHomePageManga)
                    else it
                }
            }
            viewModelScope.launchIO {
                val before = browseScreenState.value.displayMangaHolder
                val allDisplayManga = before.allDisplayManga.resyncDisplayManga(mangaRepository)
                val groups =
                    before.groupedDisplayManga.mapValues { (_, list) ->
                        list.resyncDisplayManga(mangaRepository)
                    }
                _browseScreenState.update { old ->
                    if (old.displayMangaHolder !== before) old
                    else
                        old.copy(
                            displayMangaHolder =
                                before.copy(
                                    allDisplayManga = allDisplayManga,
                                    filteredDisplayManga =
                                        allDisplayManga.filterVisibility(preferences),
                                    groupedDisplayManga = groups,
                                ),
                        )
                }
            }
        }
    }

    /** Check if can access internet */
    private fun isOnline(): Boolean {
        val isOnline = preferences.context.activeNetworkState().isOnline
        _browseScreenState.update {
            if (isOnline) {
                it.copy(hideFooterButton = false)
            } else {
                it.copy(
                    initialLoading = false,
                    hideFooterButton = true,
                    error = UiText.StringResource(R.string.no_network_connection),
                )
            }
        }
        return isOnline
    }

    private fun List<BrowseHomeSection>.toHomePageManga(): List<HomePageManga> = map {
        HomePageManga(displayScreenType = it.displayScreenType, displayManga = it.mangaList)
    }
}
