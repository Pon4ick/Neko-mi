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
import org.nekomanga.mi.linking.*
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun MigrationSheet(
    id: Long,
    store: TitleLinkStore,
    linked: LinkedTitles?,
    close: () -> Unit,
) {
    val owner by
        remember(id) { store.manga.observeMangaById(id) }
            .collectAsStateWithLifecycle(initialValue = null)
    val titles = linked?.titles?.values?.toList() ?: listOfNotNull(owner)
    var source by rememberSaveable { mutableStateOf<Long?>(if (linked == null) id else null) }
    var destination by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = titles.singleOrNull { it.id == source }
    val target = destination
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
            Review(
                R.string.mi_migrate,
                R.string.mi_transfer_error,
                close,
                load = {
                    val old = checkNotNull(source)
                    val initial = db.plan(old, target)
                    if (initial.to.chapters.isEmpty()) {
                        store.refresh(listOf(initial.to.title.toManga()))
                        db.plan(old, target).also { check(it.to.chapters.isNotEmpty()) }
                    } else initial
                },
            ) { plan, submit ->
                var options by remember(plan) { mutableStateOf(Options()) }
                var pairs by remember(plan) { mutableStateOf(plan.suggestions) }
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
                                R.string.mi_availability,
                                plan.to.chapters.size - plan.blocked,
                                plan.blocked,
                            ),
                        )
                        if (plan.blocked == plan.to.chapters.size) {
                            Text(
                                stringResource(R.string.mi_all_locked),
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = { destination = null }) {
                                Text(stringResource(R.string.mi_change_destination))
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
                        Choice(R.string.mi_status, options.status) {
                            options = options.copy(status = it)
                        }
                        Choice(R.string.mi_tracks, options.trackers) {
                            options = options.copy(trackers = it)
                        }
                        if (plan.group != null && options.keep)
                            Choice(R.string.mi_transfer_links, options.links) {
                                options = options.copy(links = it)
                            }
                        if (conflicts > 0 || plan.to.title.favorite)
                            Choice(R.string.mi_replace, options.replace) {
                                options = options.copy(replace = it)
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
                Button(
                    onClick = {
                        val frozen = pairs
                        val choice = options
                        submit { db.commitTransfer(plan, frozen, choice) }
                    },
                ) {
                    Text(stringResource(R.string.mi_migrate))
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
                                        plan.to.chapters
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
                        title = { Text("${row.label()} · ${row.progressLabel()}", maxLines = 3) },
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

@Composable
private fun ChapterEntity.progressLabel() =
    when {
        read -> stringResource(R.string.mi_finished_chapter)
        lastPageRead > 0 -> stringResource(R.string.page_, lastPageRead + 1)
        else -> stringResource(R.string.mi_not_started)
    }

private fun ChapterEntity.label() =
    listOfNotNull(vol, name, scanlator, language).filter { it.isNotBlank() }.joinToString(" · ")
