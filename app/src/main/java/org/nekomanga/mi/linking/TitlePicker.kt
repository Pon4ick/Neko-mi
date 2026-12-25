package org.nekomanga.mi.linking

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.util.manga.toDisplayManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.nekomanga.R
import org.nekomanga.domain.details.MangaDetailsPreferences
import org.nekomanga.domain.library.LibraryPreferences
import org.nekomanga.presentation.components.ButtonGroup
import org.nekomanga.presentation.components.MangaGrid
import org.nekomanga.presentation.components.MangaList
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.functions.numberOfColumns
import org.nekomanga.presentation.screens.Action
import org.nekomanga.presentation.screens.EmptyScreen
import org.nekomanga.presentation.screens.browse.*
import org.nekomanga.presentation.screens.library.LibraryDisplayMode
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun TitlePicker(
    store: TitleLinkStore,
    selected: List<Manga>,
    groupKey: String?,
    close: () -> Unit,
    initialQuery: String? = null,
    excludedSource: Long? = null,
    choose: (Long) -> Unit,
) {
    var library by rememberSaveable { mutableStateOf(initialQuery == null) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf(initialQuery.orEmpty()) }
    var candidate by rememberSaveable { mutableStateOf<Long?>(null) }
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    val pages = rememberSaveableStateHolder()
    fun back() {
        if (search) {
            search = false
            if (library) query = ""
        } else close()
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                pages.SaveableStateProvider(library) {
                    if (library) {
                        val preferences = remember { Injekt.get<PreferencesHelper>() }
                        val layout = remember { Injekt.get<LibraryPreferences>() }
                        val details = remember { Injekt.get<MangaDetailsPreferences>() }
                        val badges = remember { preferences.showBrowseSourceBadges().get() }
                        val results by
                            remember(selected, badges, excludedSource) {
                                    store.manga
                                        .observeFavoriteMangaList()
                                        .map { list ->
                                            val exclude = selected.map { it.id }.toSet()
                                            list
                                                .filterNot {
                                                    it.id in exclude ||
                                                        (excludedSource != null &&
                                                            it.identity().first == excludedSource)
                                                }
                                                .map { title ->
                                                    title
                                                        .toDisplayManga()
                                                        .copy(
                                                            sourceLabel =
                                                                if (badges) title.sourceName()
                                                                else null,
                                                        )
                                                }
                                        }
                                        .combine(snapshotFlow { query.trim() }) { entries, term ->
                                            if (term.isEmpty()) entries
                                            else
                                                entries.filter {
                                                    it.originalTitle.contains(term, true) ||
                                                        it.userTitle.contains(term, true)
                                                }
                                        }
                                        .flowOn(Dispatchers.Default)
                                }
                                .collectAsStateWithLifecycle(initialValue = null)
                        Column {
                            if (search || query.isNotEmpty()) {
                                val focus = remember { FocusRequester() }
                                LaunchedEffect(Unit) { focus.requestFocus() }
                                OutlinedTextField(
                                    query,
                                    { query = it },
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            horizontal = Size.medium,
                                            vertical = Size.small,
                                        )
                                        .focusRequester(focus),
                                    shape = MaterialTheme.shapes.extraLarge,
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = {
                                                query = ""
                                                search = false
                                            },
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                stringResource(R.string.close),
                                            )
                                        }
                                    },
                                    placeholder = {
                                        Text(stringResource(R.string.mi_link_search))
                                    },
                                    singleLine = true,
                                )
                            }
                            val entries = results
                            if (entries == null)
                                Box(
                                    Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ContainedLoadingIndicator()
                                }
                            else if (entries.isEmpty())
                                EmptyScreen(
                                    UiText.StringResource(
                                        if (query.isBlank()) R.string.mi_empty
                                        else R.string.no_results_found,
                                    ),
                                    actions =
                                        listOf(
                                            Action(UiText.StringResource(R.string.browse)) {
                                                library = false
                                                search = false
                                            },
                                        ),
                                )
                            else {
                                val outline = remember { layout.outlineOnCovers().get() }
                                val dynamic = remember { details.dynamicCovers().get() }
                                val padding = PaddingValues(Size.small)
                                if (remember { preferences.browseAsList().get() }) {
                                    MangaList(
                                        mangaList = entries,
                                        shouldOutlineCover = outline,
                                        dynamicCover = dynamic,
                                        contentPadding = padding,
                                        onClick = { candidate = it },
                                        onLongClick = { candidate = it.mangaId },
                                    )
                                } else {
                                    MangaGrid(
                                        mangaList = entries,
                                        shouldOutlineCover = outline,
                                        dynamicCover = dynamic,
                                        contentPadding = padding,
                                        columns =
                                            numberOfColumns(
                                                rawValue = remember { layout.gridSize().get() },
                                            ),
                                        isComfortable =
                                            remember {
                                                layout.layout().get() !=
                                                    LibraryDisplayMode.CompactGrid
                                            },
                                        onClick = { candidate = it },
                                        onLongClick = { candidate = it.mangaId },
                                    )
                                }
                            }
                        }
                    } else {
                        CompositionLocalProvider(LocalOpenTitle provides { candidate = it }) {
                            Catalog(
                                viewModel(viewModelStoreOwner = owner),
                                search,
                                { search = false },
                                initialQuery,
                            ) {
                                candidate = it
                            }
                        }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = Size.medium, vertical = Size.small),
                    horizontalArrangement = Arrangement.spacedBy(Size.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ButtonGroup(
                        modifier = Modifier.weight(1f),
                        items = listOf(true, false),
                        selectedItem = library,
                        onItemClick = {
                            library = it
                            search = false
                        },
                    ) {
                        Text(stringResource(if (it) R.string.library else R.string.browse))
                    }
                    FilledTonalIconButton(
                        modifier = Modifier.size(Size.huge),
                        onClick = { if (search) back() else search = true },
                    ) {
                        Icon(
                            if (search) Icons.Default.Close else Icons.Default.Search,
                            stringResource(if (search) R.string.close else R.string.search),
                        )
                    }
                }
            }
        }

        candidate?.let { id ->
            val title by
                remember(id) { store.manga.observeMangaById(id) }
                    .collectAsStateWithLifecycle(initialValue = null)
            val rows by remember {
                store.links.observe()
            }
                .collectAsStateWithLifecycle(initialValue = null)
            val sameSource = excludedSource != null && title?.identity()?.first == excludedSource
            val duplicate =
                selected.any { it.identity() == title?.identity() } ||
                    rows.orEmpty().groups().any { it.key != groupKey && id in it.members }
            AlertDialog(
                onDismissRequest = { candidate = null },
                title = { Text(stringResource(R.string.mi_link_select)) },
                text = {
                    val entry = title
                    Column(verticalArrangement = Arrangement.spacedBy(Size.smedium)) {
                        if (entry == null) ContainedLoadingIndicator()
                        else {
                            TitleRow(entry)
                            Text(entry.url, style = MaterialTheme.typography.bodySmall)
                            Text(
                                stringResource(
                                    if (sameSource) R.string.mi_same_source
                                    else if (duplicate) R.string.mi_link_duplicate
                                    else if (initialQuery != null) R.string.mi_target_hint
                                    else R.string.mi_link_hint,
                                ),
                                color =
                                    if (sameSource || duplicate) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = title != null && rows != null && !duplicate && !sameSource,
                        onClick = { choose(id) },
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { candidate = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun Catalog(
    vm: BrowseViewModel,
    search: Boolean,
    dismiss: () -> Unit,
    initialQuery: String?,
    select: (Long) -> Unit,
) {
    val state by vm.browseScreenState.collectAsStateWithLifecycle()
    val open = rememberOpenTitle()
    val pick: (Long) -> Unit = { if (it < 0) vm.preview(it)?.let(open) else select(it) }
    LaunchedEffect(vm) { vm.initSearch(initialQuery.orEmpty()) }
    val deepLink by vm.deepLinkMangaFlow.collectAsStateWithLifecycle()
    LaunchedEffect(deepLink) {
        deepLink?.let {
            vm.onDeepLinkMangaHandled()
            select(it)
        }
    }
    if (search)
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            BrowseBottomSheet(
                BrowseBottomSheetScreen.FilterSheet,
                state,
                vm::addNewCategory,
                FilterActions(
                    vm::catalog,
                    vm::editNative,
                    vm::refreshSources,
                    vm::selectSources,
                    vm::getSearchPage,
                    vm::saveFilter,
                    vm::deleteFilter,
                    vm::markFilterAsDefault,
                    vm::loadFilter,
                    vm::resetFilter,
                    vm::filterChanged,
                ),
                dismiss,
            )
        }
    when {
        state.initialLoading || !state.deepLinkHandled ->
            Column(
                Modifier.fillMaxSize().padding(Size.medium),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Size.medium, Alignment.CenterVertically),
            ) {
                ContainedLoadingIndicator()
                if (initialQuery != null)
                    Text(
                        stringResource(
                            R.string.mi_searching_catalogs,
                            state.filters.query.text.ifBlank { initialQuery },
                            state.selection.ifEmpty { state.sourceNames.keys }.size,
                        ),
                    )
            }
        state.error != null ->
            EmptyScreen(
                state.error!!,
                actions = listOf(Action(UiText.StringResource(R.string.retry), vm::retry)),
            )
        initialQuery != null &&
            state.endReached &&
            state.failed.isEmpty() &&
            state.unsupported.isEmpty() &&
            state.displayMangaHolder.filteredDisplayManga.isEmpty() ->
            EmptyScreen(
                UiText.StringResource(R.string.mi_empty_catalogs),
                actions = listOf(Action(UiText.StringResource(R.string.retry), vm::getSearchPage)),
            )
        else ->
            BrowseFilterPage(
                state = state,
                retry = vm::retry,
                displayMangaHolder = state.displayMangaHolder,
                isList = state.isList,
                isComfortableGrid = state.isComfortableGrid,
                outlineCovers = state.outlineCovers,
                dynamicCovers = state.dynamicCovers,
                rawColumnCount = state.rawColumnCount,
                pageLoading = state.pageLoading,
                lastPage = state.endReached,
                contentPadding = PaddingValues(Size.small),
                onClick = pick,
                onLongClick = { pick(it.mangaId) },
                loadNextPage = vm::loadNextItems,
            )
    }
}
