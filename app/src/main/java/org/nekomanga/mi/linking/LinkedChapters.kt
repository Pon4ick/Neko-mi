package org.nekomanga.mi.linking

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.MangaConstants.DownloadAction
import eu.kanade.tachiyomi.ui.manga.MangaConstants.MangaDetailScreenState
import eu.kanade.tachiyomi.ui.manga.MangaConstants.ScanlatorFilter
import eu.kanade.tachiyomi.ui.manga.MangaConstants.ScanlatorOption
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.constants.MdConstants
import org.nekomanga.domain.chapter.ChapterItem
import org.nekomanga.domain.chapter.toSimpleChapter
import org.nekomanga.mi.sources.SourceResolver
import org.nekomanga.presentation.components.CheckboxRow
import org.nekomanga.presentation.components.theme.ThemeColorState
import org.nekomanga.presentation.theme.Size

internal fun Set<String>.withScanlatorChange(option: ScanlatorOption?): Set<String> =
    when {
        option == null -> emptySet()
        option.disabled -> this + option.name
        else -> this - option.name
    }

internal fun ScanlatorFilter.withSelection(disabled: Set<String>?): ScanlatorFilter =
    if (disabled == null) this
    else copy(scanlators = scanlators.map { it.copy(disabled = it.name in disabled) })

// Neko seeds every title with a MangaDex option, even for extension-only groups.
internal fun ScanlatorFilter.legacySources(dexOwner: Boolean) = scanlators.filter {
    it.name != MdConstants.name || (dexOwner && (scanlators.size > 1 || it.disabled))
}

internal fun Manga.sourceKey() =
    if (SourceResolver.supportsDexAccount(this)) "dex" else source.toString()

internal fun Set<String>.validHiddenSources(available: Set<String>): Set<String> =
    if (available.size <= 1) emptySet() else intersect(available)

internal fun List<Release>.visibleReleases(hidden: Set<String>) =
    if (hidden.isEmpty()) this else filterNot { it.owner.sourceKey() in hidden }

internal fun List<ChapterItem>.byOwner() = groupBy { it.chapter.mangaId }.values

internal class LinkedChapters(
    val state: MangaDetailScreenState,
    val filters: @Composable (ThemeColorState) -> Unit,
    val refresh: () -> Unit,
    val failures: String,
) {
    val shown
        get() =
            if (state.general.isSearching) state.general.searchChapters
            else state.chapters.activeChapters

    fun download(vm: MangaViewModel, selection: List<ChapterItem>, action: DownloadAction) {
        val candidates =
            when (action) {
                DownloadAction.DownloadAll,
                DownloadAction.RemoveAll -> shown
                DownloadAction.RemoveRead -> shown.filter { it.chapter.read && it.isDownloaded }
                DownloadAction.DownloadUnread -> shown.filterNot { it.chapter.read }
                is DownloadAction.DownloadNextUnread ->
                    shown
                        .filter {
                            !it.chapter.read && it.isNotDownloaded && !it.chapter.isUnavailable
                        }
                        .sortedBy { it.chapter.chapterNumber }
                        .take(action.numberToDownload)
                else -> selection
            }
        when (action) {
            DownloadAction.RemoveAll,
            DownloadAction.RemoveRead ->
                candidates.byOwner().forEach { vm.deleteChapters(it, false, true) }
            DownloadAction.Remove,
            DownloadAction.Cancel,
            DownloadAction.ImmediateDownload ->
                candidates.byOwner().forEach { vm.downloadChapters(it, action) }
            else ->
                candidates
                    .filter { !it.isDownloaded && !it.chapter.isUnavailable }
                    .byOwner()
                    .forEach { vm.downloadChapters(it, DownloadAction.Download) }
        }
    }
}

@Composable
internal fun rememberLinkedChapters(
    vm: MangaViewModel,
    store: TitleLinkStore,
    linked: LinkedTitles,
    original: MangaDetailScreenState,
    query: String?,
): LinkedChapters {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val key = linked.group.key
    val prefs = remember { context.getSharedPreferences("mi_link_filters", Context.MODE_PRIVATE) }
    val sources = linked.titles.values.distinctBy { it.sourceKey() }
    val available = sources.map { it.sourceKey() }.toSet()
    var hidden by
        remember(key, available) {
            mutableStateOf(
                prefs.getStringSet(key, emptySet()).orEmpty().validHiddenSources(available),
            )
        }
    LaunchedEffect(key, available) {
        if (prefs.getStringSet(key, emptySet()).orEmpty() != hidden) {
            prefs.edit { putStringSet(key, hidden) }
        }
    }
    var grouped by remember(key) { mutableStateOf(prefs.getBoolean("sort:$key", false)) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf("") }
    val others = linked.titles.filterKeys { it != vm.mangaId }.values.toList()
    fun refresh(titles: List<Manga>) {
        if (busy || titles.isEmpty()) return
        busy = true
        scope.launch {
            try {
                failed = store.refresh(titles).joinToString { it.sourceName() }
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(key, linked.group.members) { refresh(others.filterNot { it.initialized }) }
    val releases = remember(linked) { store.releases(linked) }
    val current by rememberUpdatedState(original.chapters)
    val disabled by vm.linkedScanlators.collectAsStateWithLifecycle(initialValue = null)
    val rows by
        remember(releases) {
                combine(
                        releases,
                        store.downloads.queueState,
                        snapshotFlow { hidden },
                    ) { chapters, queue, excluded ->
                        val queued = queue.associateBy { it.chapterItem.id }
                        val labels = linked.titles.mapValues { it.value.sourceName() }
                        chapters.visibleReleases(excluded).mapNotNull { release ->
                            val chapter =
                                release.chapter.toSimpleChapter() ?: return@mapNotNull null
                            val task = queued[chapter.id]
                            ChapterItem(
                                chapter.copy(isUnavailable = !release.available),
                                if (release.local) Download.State.DOWNLOADED
                                else task?.status ?: Download.State.NOT_DOWNLOADED,
                                task?.progress ?: 0,
                                labels[chapter.mangaId],
                            )
                        }
                    }
                    .combine(snapshotFlow { Triple(grouped, current, disabled) }) { items, options
                        ->
                        val (bySource, state, _) = options
                        val result =
                            vm.linkedChapters(
                                linked.titles.getValue(vm.mangaId),
                                items,
                                state,
                            )
                        if (bySource)
                            result.copy(
                                activeChapters = result.activeChapters.sortedBy { it.sourceLabel },
                            )
                        else result
                    }
                    .flowOn(Dispatchers.Default)
            }
            .collectAsStateWithLifecycle(initialValue = original.chapters)
    val selection =
        remember(rows.chapterScanlatorFilter, disabled) {
            rows.chapterScanlatorFilter.withSelection(disabled)
        }
    val found by
        produceState(emptyList<ChapterItem>(), rows.activeChapters, query) {
            value =
                if (query == null) emptyList()
                else
                    withContext(Dispatchers.Default) {
                        rows.activeChapters.filter { item ->
                            item.sourceLabel.orEmpty().contains(query, true) ||
                                item.chapter.chapterTitle.contains(query, true) ||
                                item.chapter.name.contains(query, true) ||
                                item.chapter.scanlator.contains(query, true)
                        }
                    }
        }
    return LinkedChapters(
        original.copy(
            chapters = rows.copy(chapterScanlatorFilter = selection),
            general =
                original.general.copy(
                    isRefreshing = busy || original.general.isRefreshing,
                    searchChapters = found,
                ),
        ),
        filters = { theme ->
            val owner = linked.titles.getValue(vm.mangaId)
            val legacy =
                original.chapters.chapterSourceFilter
                    .withSelection(disabled)
                    .legacySources(owner.sourceKey() == "dex")
            val custom = sources.filterNot {
                it.sourceKey() == "dex" && legacy.any { option -> option.name == MdConstants.name }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Size.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.mi_link_sources),
                    Modifier.weight(1f).padding(vertical = Size.medium),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (hidden.isNotEmpty() || grouped || legacy.any { it.disabled }) {
                    TextButton(
                        onClick = {
                            legacy
                                .filter { it.disabled }
                                .forEach {
                                    vm.changeLinkedScanlator(owner, it.copy(disabled = false))
                                }
                            hidden = emptySet()
                            grouped = false
                            prefs.edit {
                                remove(key)
                                remove("sort:$key")
                            }
                        },
                    ) {
                        Text(stringResource(R.string.reset), color = theme.primaryColor)
                    }
                }
            }
            if (sources.size > 1)
                CheckboxRow(
                    grouped,
                    {
                        grouped = it
                        prefs.edit { putBoolean("sort:$key", it) }
                    },
                    stringResource(R.string.mi_link_sort),
                    Modifier.fillMaxWidth(),
                    themeColorState = theme,
                )
            legacy.forEach { option ->
                val dex = option.name == MdConstants.name
                CheckboxRow(
                    !option.disabled && (!dex || "dex" !in hidden),
                    { checked ->
                        if (dex && "dex" in hidden) {
                            hidden = hidden - "dex"
                            prefs.edit { putStringSet(key, hidden) }
                        }
                        vm.changeLinkedScanlator(owner, option.copy(disabled = !checked))
                    },
                    option.name,
                    Modifier.fillMaxWidth(),
                    themeColorState = theme,
                )
            }
            custom.forEach { title ->
                val source = title.sourceKey()
                CheckboxRow(
                    source !in hidden,
                    {
                        hidden = if (it) hidden - source else hidden + source
                        prefs.edit { putStringSet(key, hidden) }
                    },
                    title.sourceName(),
                    Modifier.fillMaxWidth(),
                    disabled = sources.size == 1,
                    themeColorState = theme,
                )
            }
        },
        refresh = {
            vm.onRefresh()
            refresh(others)
        },
        failures = failed,
    )
}
