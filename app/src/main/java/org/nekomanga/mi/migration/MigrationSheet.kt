package org.nekomanga.mi.migration

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.entity.ChapterEntity
import org.nekomanga.data.database.mapper.toManga
import org.nekomanga.mi.alternatives.alternativeAvailable
import org.nekomanga.mi.linking.*
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private suspend fun AppDatabase.validateAlternative(target: Long, providerKey: String) {
    if (links().all().groups().any { target in it.members }) {
        throw ReviewBlocked(R.string.alt_linked_destination)
    }
    if (!alternativeAvailable(target, providerKey))
        throw ReviewBlocked(R.string.alt_provider_unavailable)
}

@Composable
internal fun MigrationSheet(
    id: Long,
    store: TitleLinkStore,
    linked: LinkedTitles?,
    alternative: Pair<Long, String>? = null,
    close: () -> Unit,
) {
    val preselected = alternative?.first
    val providerKey = alternative?.second
    val owner by
        remember(id) { store.manga.observeMangaById(id) }
            .collectAsStateWithLifecycle(initialValue = null)
    val titles = linked?.titles?.values?.toList() ?: listOfNotNull(owner)
    var source by
        rememberSaveable(id, preselected) {
            mutableStateOf(id.takeIf { linked == null || preselected != null })
        }
    var destination by rememberSaveable(id, preselected) { mutableStateOf(preselected) }
    val selected = titles.singleOrNull { it.id == source }
    val target = preselected ?: destination
    var fetchChapters by remember(id, target, providerKey) { mutableStateOf(false) }
    val db = remember { Injekt.get<AppDatabase>() }
    when {
        target == null && selected?.favorite != true ->
            AlertDialog(
                onDismissRequest = close,
                title = { Text(stringResource(R.string.mi_migrate)) },
                text = {
                    LazyColumn {
                        if (titles.none { it.favorite })
                            item { Text(stringResource(R.string.mi_library_required)) }
                        items(titles.filter { it.favorite }, key = { it.id!! }) { title ->
                            TextButton(onClick = { source = title.id }) {
                                Text("${title.title} · ${title.sourceName()}")
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        target == null ->
            TitlePicker(
                store,
                titles,
                null,
                close,
                checkNotNull(selected).title,
                selected.identity().first,
            ) {
                destination = it
            }
        else ->
            key(id, target, alternative, fetchChapters) {
                Review(
                    R.string.mi_migrate,
                    R.string.mi_transfer_error,
                    close,
                    load = {
                        val old = if (preselected != null) id else checkNotNull(source)
                        if (providerKey != null) db.validateAlternative(target, providerKey)
                        val initial = db.plan(old, target, providerKey)
                        val plan =
                            if (
                                initial.to.chapters.isEmpty() &&
                                    (preselected == null || fetchChapters)
                            ) {
                                val failures = store.refresh(listOf(initial.to.title.toManga()))
                                if (providerKey != null) {
                                    db.validateAlternative(target, providerKey)
                                    check(failures.isEmpty())
                                }
                                db.plan(old, target, providerKey).also {
                                    check(it.to.chapters.isNotEmpty())
                                    if (preselected != null) {
                                        check(
                                            it.to.title.source == initial.to.title.source &&
                                                it.to.title.url == initial.to.title.url,
                                        )
                                    }
                                }
                            } else initial
                        plan to
                            if (preselected != null) plan.availableDestination()
                            else plan.destinations
                    },
                ) { (plan, allowed), submit ->
                    if (preselected != null && plan.to.chapters.isEmpty()) {
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            item {
                                Text(
                                    stringResource(
                                        R.string.alt_load_warning,
                                        plan.to.title.toManga().caption(),
                                    ),
                                )
                            }
                        }
                        Button(onClick = { fetchChapters = true }) {
                            Text(stringResource(R.string.alt_load_chapters))
                        }
                        return@Review
                    }
                    val blocked =
                        if (preselected != null) plan.to.chapters.size - allowed.size
                        else plan.blocked
                    val protectStatus = preselected != null && plan.protectStatus
                    var options by
                        remember(plan) { mutableStateOf(Options(status = !protectStatus)) }
                    val guard = preselected?.let {
                        AlternativeGuard(
                            id,
                            it,
                            allowed.keys,
                            providerKey = checkNotNull(providerKey),
                            replaceStatus = protectStatus && options.status,
                        )
                    }
                    var pairs by
                        remember(plan) {
                            mutableStateOf(plan.suggestions.filterValues { it in allowed })
                        }
                    var editing by remember { mutableStateOf<ChapterEntity?>(null) }
                    val conflicts =
                        remember(pairs) {
                            plan.affected.count { row ->
                                plan.destinations[pairs[row.id]]?.conflicts(row) == true
                            }
                        }
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(Size.tiny),
                    ) {
                        item {
                            Text(
                                "${plan.from.title.displayTitle()} · ${plan.from.title.toManga().sourceName()} → ${plan.to.title.title} · ${plan.to.title.toManga().sourceName()}",
                            )
                            Text(
                                stringResource(
                                    if (guard == null) R.string.mi_availability
                                    else R.string.alt_available,
                                    plan.to.chapters.size - blocked,
                                    blocked,
                                ),
                            )
                            if (blocked == plan.to.chapters.size) {
                                Text(
                                    stringResource(
                                        if (guard == null) R.string.mi_all_locked
                                        else R.string.alt_unavailable,
                                    ),
                                    color = MaterialTheme.colorScheme.error,
                                )
                                if (guard == null) {
                                    TextButton(onClick = { destination = null }) {
                                        Text(stringResource(R.string.mi_change_destination))
                                    }
                                }
                            }
                            if (plan.to.title.favorite)
                                Text(stringResource(R.string.mi_destination_local))
                            Text(
                                stringResource(
                                    R.string.mi_match_counts,
                                    pairs.size,
                                    plan.affected.size - pairs.size,
                                    conflicts,
                                ),
                            )
                            Text(
                                stringResource(
                                    R.string.mi_migration_counts,
                                    plan.from.history.size,
                                    plan.from.chapters.count { it.bookmark },
                                    plan.from.categories.size,
                                    plan.from.tracks.size,
                                ),
                            )
                            Text(stringResource(R.string.mi_keep_hint))
                            Choice(R.string.mi_keep, options.keep) {
                                options = options.copy(keep = it, links = !it || options.links)
                            }
                            Choice(R.string.mi_copy_progress, options.progress) {
                                options = options.copy(progress = it)
                            }
                            Choice(R.string.mi_marks, options.bookmarks) {
                                options = options.copy(bookmarks = it)
                            }
                            Choice(R.string.mi_history, options.history) {
                                options = options.copy(history = it)
                            }
                            Choice(R.string.mi_categories, options.categories) {
                                options = options.copy(categories = it)
                            }
                            Choice(
                                if (protectStatus) R.string.alt_replace_status
                                else R.string.mi_status,
                                options.status,
                            ) {
                                options = options.copy(status = it)
                            }
                            Choice(R.string.mi_tracks, options.trackers) {
                                options = options.copy(trackers = it)
                            }
                            if (plan.group != null && options.keep)
                                Choice(R.string.mi_transfer_links, options.links) {
                                    options = options.copy(links = it)
                                }
                            if (guard == null && (conflicts > 0 || plan.to.title.favorite)) {
                                Choice(R.string.mi_replace, options.replace) {
                                    options = options.copy(replace = it)
                                }
                            } else if (guard != null && options.progress && conflicts > 0) {
                                Choice(R.string.alt_replace_progress, options.replace) {
                                    options = options.copy(replace = it)
                                }
                            }
                            Text(stringResource(R.string.mi_manual))
                        }
                        items(plan.affected, key = { it.id }) { row ->
                            val match = plan.destinations[pairs[row.id]]
                            TextButton(onClick = { editing = row }) {
                                Column {
                                    Text("${row.label()} · ${row.progressLabel()}")
                                    if (match == null) Text(stringResource(R.string.mi_skip))
                                    else {
                                        Text("→ ${match.label()}")
                                        Text(
                                            stringResource(
                                                R.string.mi_progress_result,
                                                match.progressLabel(),
                                                match.mergeProgress(row, options).progressLabel(),
                                            ),
                                        )
                                        if (match.lockedForMigration())
                                            Text(
                                                stringResource(R.string.mi_locked_pair),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                    }
                                }
                            }
                        }
                    }
                    var confirming by remember(plan) { mutableStateOf(false) }
                    fun transfer() {
                        val frozen = pairs
                        val choice = options
                        submit {
                            if (guard != null)
                                db.validateAlternative(guard.target, guard.providerKey)
                            db.commitTransfer(plan, frozen, choice, guard)
                        }
                    }
                    Button(
                        enabled = guard == null || allowed.isNotEmpty(),
                        onClick = { if (preselected == null) transfer() else confirming = true },
                    ) {
                        Text(stringResource(R.string.mi_migrate))
                    }
                    if (confirming) {
                        val labels = buildList {
                            if (pairs.isNotEmpty()) {
                                if (options.progress) add(R.string.mi_copy_progress)
                                if (options.bookmarks) add(R.string.mi_marks)
                                if (options.history) add(R.string.mi_history)
                            }
                            if (options.categories) add(R.string.mi_categories)
                            if (options.trackers) add(R.string.mi_tracks)
                            if (options.links && plan.group != null && options.keep)
                                add(R.string.mi_transfer_links)
                        }
                        AlertDialog(
                            onDismissRequest = { confirming = false },
                            title = { Text(stringResource(R.string.alt_confirm)) },
                            text = {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(Size.small)) {
                                    item {
                                        Text(
                                            stringResource(
                                                R.string.alt_transfer,
                                                plan.from.title.toManga().caption(),
                                                plan.to.title.toManga().caption(),
                                            ),
                                        )
                                        Text(
                                            stringResource(
                                                R.string.mi_match_counts,
                                                pairs.size,
                                                plan.affected.size - pairs.size,
                                                conflicts,
                                            ),
                                        )
                                    }
                                    items(labels) { Text(stringResource(it)) }
                                    item {
                                        Text(
                                            stringResource(
                                                R.string.alt_status_result,
                                                stringResource(
                                                    plan.to.title.followStatus.stringRes,
                                                ),
                                                stringResource(
                                                    plan.resultStatus(options, guard).stringRes,
                                                ),
                                            ),
                                        )
                                        if (options.progress && conflicts > 0) {
                                            Text(
                                                stringResource(
                                                    if (options.replace)
                                                        R.string.alt_replace_progress
                                                    else R.string.alt_keep_conflicts,
                                                ),
                                            )
                                        }
                                        Text(
                                            stringResource(
                                                if (options.keep) R.string.mi_keep
                                                else R.string.alt_archive,
                                            ),
                                        )
                                        Text(stringResource(R.string.alt_pair_warning))
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        confirming = false
                                        transfer()
                                    },
                                ) {
                                    Text(stringResource(R.string.mi_migrate))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirming = false }) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                            },
                        )
                    }
                    editing?.let { row ->
                        var query by remember { mutableStateOf("") }
                        val candidates by
                            key(query, pairs, row) {
                                produceState<List<ChapterEntity>?>(null) {
                                    val term = query.trim()
                                    value =
                                        withContext(Dispatchers.Default) {
                                            val number = term.toFloatOrNull()
                                            val used = (pairs - row.id).values.toSet()
                                            allowed.values
                                                .filter {
                                                    it.id !in used &&
                                                        (it.label().contains(term, true) ||
                                                            it.url.contains(term, true) ||
                                                            it.chapterNumber == number)
                                                }
                                                .sortedWith(
                                                    compareByDescending<ChapterEntity> {
                                                            it.chapterNumber == row.chapterNumber
                                                        }
                                                        .thenBy { it.lockedForMigration() }
                                                        .thenByDescending {
                                                            it.language == row.language
                                                        },
                                                )
                                        }
                                }
                            }
                        AlertDialog(
                            onDismissRequest = { editing = null },
                            title = {
                                Text("${row.label()} · ${row.progressLabel()}", maxLines = 3)
                            },
                            text = {
                                Column {
                                    OutlinedTextField(
                                        query,
                                        { query = it },
                                        label = { Text(stringResource(R.string.search)) },
                                    )
                                    if (candidates == null) ContainedLoadingIndicator()
                                    else if (candidates.orEmpty().isEmpty())
                                        Text(stringResource(R.string.no_results_found))
                                    LazyColumn {
                                        items(candidates.orEmpty(), key = { it.id }) { candidate ->
                                            TextButton(
                                                onClick = {
                                                    pairs = pairs + (row.id to candidate.id)
                                                    editing = null
                                                },
                                            ) {
                                                Column {
                                                    Text(candidate.label())
                                                    Text(
                                                        stringResource(
                                                            R.string.mi_progress_result,
                                                            candidate.progressLabel(),
                                                            candidate
                                                                .mergeProgress(row, options)
                                                                .progressLabel(),
                                                        ),
                                                    )
                                                    if (candidate.lockedForMigration())
                                                        Text(
                                                            stringResource(R.string.mi_locked_pair),
                                                            color = MaterialTheme.colorScheme.error,
                                                        )
                                                    Text(
                                                        candidate.url,
                                                        style = MaterialTheme.typography.bodySmall,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        pairs = pairs - row.id
                                        editing = null
                                    },
                                ) {
                                    Text(stringResource(R.string.mi_skip))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { editing = null }) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                            },
                        )
                    }
                }
            }
    }
}

@Composable
private fun ChapterEntity.progressLabel() =
    when {
        read -> stringResource(R.string.mi_finished_chapter)
        lastPageRead > 0 -> stringResource(R.string.page_, lastPageRead + 1)
        else -> stringResource(R.string.mi_not_started)
    }

private fun ChapterEntity.label() =
    listOfNotNull(vol, name, scanlator, language).filter { it.isNotBlank() }.joinToString(" · ")
