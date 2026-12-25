package org.nekomanga.mi.alternatives

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.wasabeef.gap.Gap
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.nekomanga.R
import org.nekomanga.mi.integration.WatchCatalogPackages
import org.nekomanga.presentation.theme.Size

private enum class Sort(val label: Int) {
    Match(R.string.alt_relevance),
    Count(R.string.alt_count),
    Updated(R.string.alt_freshness),
}

// Collect at the screen, even when the lazy header is off screen.
@Composable
internal fun alternativeSources(
    id: Long,
    dynamicCovers: Boolean,
    inLibrary: Boolean,
    open: (Long) -> Unit,
    migrate: (Long, String) -> Unit,
): @Composable () -> Unit {
    val model = viewModel(key = "alternatives:$id") { AlternativesViewModel(id) }
    val state = model.state.collectAsStateWithLifecycle()
    WatchSources(state, model)
    var showAll by rememberSaveable(id) { mutableStateOf(false) }
    var settings by rememberSaveable(id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var resolving by remember(id) { mutableStateOf<Job?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    val select: (Alternative, Boolean) -> Unit = { item, transfer ->
        if (resolving == null) {
            resolving = scope.launch {
                try {
                    val target = model.resolve(item)
                    if (target == null || target == id) failed = true
                    else {
                        showAll = false
                        if (transfer) migrate(target, item.source.key) else open(target)
                    }
                } finally {
                    resolving = null
                }
            }
        }
    }
    if (showAll) {
        ComparisonSheet(
            state.value,
            dynamicCovers,
            inLibrary,
            model::refresh,
            model::compare,
            select,
            settings = { settings = true },
            close = { showAll = false },
        )
    }
    if (settings) AlternativePreferences(state.value, model::save) { settings = false }
    if (resolving != null || failed) {
        val dismiss = {
            resolving?.cancel()
            failed = false
        }
        AlertDialog(
            onDismissRequest = dismiss,
            text = {
                if (failed) Text(stringResource(R.string.alt_open_error))
                else
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ContainedLoadingIndicator()
                    }
            },
            confirmButton = {
                TextButton(onClick = dismiss) {
                    Text(
                        stringResource(
                            if (failed) android.R.string.ok else android.R.string.cancel,
                        ),
                    )
                }
            },
        )
    }
    return {
        AlternativeStrip(
            state.value,
            dynamicCovers,
            model::refresh,
            { settings = true },
            { showAll = true },
            { select(it, false) },
        )
    }
}

@Composable
private fun WatchSources(state: State<AlternativesState>, model: AlternativesViewModel) {
    val sources = state.value.sources
    WatchCatalogPackages(remember(sources) { sources.map { it.key }.toSet() }, model::rescan)
}

@Composable
private fun AlternativeStrip(
    state: AlternativesState,
    dynamic: Boolean,
    refresh: () -> Unit,
    settings: () -> Unit,
    viewAll: () -> Unit,
    open: (Alternative) -> Unit,
) {
    val pending = state.loading || state.enriching
    Column(Modifier.fillMaxWidth().padding(bottom = Size.small)) {
        Column(Modifier.padding(horizontal = Size.medium)) {
            Heading(state, refresh, settings, viewAll)
            if (!pending) DiscoveryStatus(state, refresh)
        }
        if (state.results.isNotEmpty() || pending) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Size.medium, vertical = Size.small),
                horizontalArrangement = Arrangement.spacedBy(Size.smedium),
            ) {
                items(state.results, key = { it.key }) { item ->
                    CompactAlternative(item, dynamic, Modifier.animateItem()) { open(item) }
                }
                if (pending) {
                    // Do not anchor the first visible item to the loader when results arrive.
                    item(key = if (state.results.isEmpty()) "initial" else "pending") {
                        PendingAlternative(
                            Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(
    state: AlternativesState,
    refresh: () -> Unit,
    settings: () -> Unit,
    viewAll: (() -> Unit)? = null,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.alt_title),
            Modifier.weight(1f).widthIn(min = Size.squareCoverLarge),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = refresh, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, stringResource(R.string.alt_refresh))
            }
            IconButton(onClick = settings) {
                Icon(Icons.Outlined.Settings, stringResource(R.string.alt_settings))
            }
            if (viewAll != null && state.results.isNotEmpty()) {
                TextButton(onClick = viewAll) {
                    Text(stringResource(R.string.alt_all, state.results.size))
                }
            }
        }
    }
}

@Composable
private fun DiscoveryStatus(state: AlternativesState, refresh: () -> Unit) {
    when {
        state.searching -> {
            Text(
                stringResource(R.string.alt_checked, state.done, state.total),
                style = MaterialTheme.typography.labelMedium,
            )
            LinearWavyProgressIndicator(
                progress = { state.done.toFloat() / state.total },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        state.loading -> ContainedLoadingIndicator()
        state.error ->
            Text(
                stringResource(R.string.alt_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        state.total == 0 ->
            Text(
                stringResource(R.string.alt_no_sources),
                style = MaterialTheme.typography.bodySmall,
            )
        !state.searched ->
            TextButton(onClick = refresh) { Text(stringResource(R.string.alt_search)) }
        state.results.isEmpty() ->
            Text(
                stringResource(
                    if (state.failed > 0) R.string.alt_empty_available else R.string.alt_empty,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
    }
}

@Composable
private fun ComparisonSheet(
    state: AlternativesState,
    dynamic: Boolean,
    inLibrary: Boolean,
    refresh: () -> Unit,
    compare: (Alternative) -> Unit,
    select: (Alternative, Boolean) -> Unit,
    settings: () -> Unit,
    close: () -> Unit,
) {
    var sort by rememberSaveable { mutableStateOf(Sort.Match) }
    val rows =
        remember(sort, state.results) {
            when (sort) {
                Sort.Match -> state.results.sortedByDescending { it.score }
                Sort.Count -> state.results.sortedByDescending { it.chapters?.count }
                Sort.Updated -> state.results.sortedByDescending { it.chapters?.updatedAt }
            }
        }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding =
                PaddingValues(start = Size.medium, end = Size.medium, bottom = Size.medium),
            verticalArrangement = Arrangement.spacedBy(Size.small),
        ) {
            item {
                Heading(state, refresh, settings)
                DiscoveryStatus(state, refresh)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Size.small)) {
                    Sort.entries.forEach { option ->
                        FilterChip(
                            selected = sort == option,
                            onClick = { sort = option },
                            label = { Text(stringResource(option.label)) },
                        )
                    }
                }
                Gap(Size.small)
                Text(
                    stringResource(R.string.alt_current, state.currentName),
                    style = MaterialTheme.typography.titleSmall,
                )
                state.current?.let { ChapterDetails(it) }
                if (!inLibrary && rows.any { !it.sameProvider })
                    Text(
                        stringResource(R.string.alt_library),
                        style = MaterialTheme.typography.bodySmall,
                    )
            }
            items(rows, key = { it.key }) { row ->
                AlternativeRow(
                    row,
                    dynamic,
                    inLibrary && !row.sameProvider,
                    compare = { compare(row) },
                    open = { select(row, false) },
                    migrate = { select(row, true) },
                )
            }
        }
    }
}
