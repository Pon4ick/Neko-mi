package org.nekomanga.mi.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.room.withTransaction
import org.nekomanga.R
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.mi.migration.*
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun ImportControls() {
    val resolver = LocalContext.current.contentResolver
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var archive by rememberSaveable { mutableStateOf(false) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file = it }
    val db = remember { Injekt.get<AppDatabase>() }
    Column(Modifier.fillMaxWidth().padding(horizontal = Size.medium)) {
        TextButton(onClick = { pick.launch(arrayOf("*/*")) }) {
            Text(stringResource(R.string.mi_import))
        }
        TextButton(onClick = { archive = true }) { Text(stringResource(R.string.mi_archive)) }
    }
    file?.let { uri ->
        Review(
            R.string.mi_import,
            R.string.mi_import_error,
            { file = null },
            load = { db.inspect(MihonReader.read(requireNotNull(resolver.openInputStream(uri)))) },
        ) { plan, submit ->
            var replace by remember { mutableStateOf(false) }
            val rows = plan.rows
            val backup = plan.file
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(Size.small),
            ) {
                item {
                    Text(
                        stringResource(
                            R.string.mi_supported,
                            rows.size,
                            rows.count { it.local != null },
                            backup.categories.size,
                            rows.sumOf { it.incoming.chapters.size },
                            rows.sumOf { it.incoming.history.size },
                            rows.sumOf { row -> row.incoming.chapters.count { it.bookmark } },
                            rows.sumOf { it.incoming.tracks.size },
                        ),
                    )
                    Text(
                        stringResource(
                            R.string.mi_skipped,
                            plan.missing.size,
                            backup.skipped,
                            backup.titles.size - rows.size,
                            backup.orphanHistory,
                            plan.unresolved,
                            backup.unsupportedTracks,
                            backup.settings,
                            backup.unsupported,
                        ),
                    )
                    Text(stringResource(R.string.mi_conflicts, plan.conflicts, plan.tracks))
                    if (plan.conflicts > 0)
                        Choice(R.string.mi_import_replace, replace) { replace = it }
                }
                items(rows, key = { "${it.incoming.source}:${it.incoming.url}" }) { row ->
                    Text("${row.incoming.title} · ${row.incoming.source}")
                    if (row.conflicts + row.trackConflicts > 0)
                        Text(
                            stringResource(
                                R.string.mi_conflicts,
                                row.conflicts,
                                row.trackConflicts,
                            ),
                        )
                }
            }
            Button(
                enabled = rows.isNotEmpty(),
                onClick = {
                    val overwrite = replace
                    submit { db.importMihon(plan, overwrite) }
                },
            ) {
                Text(stringResource(R.string.mi_import))
            }
        }
    }
    if (archive)
        Review(
            R.string.mi_archive,
            R.string.mi_transfer_error,
            { archive = false },
            load = { db.transfers().archive() },
        ) { rows, submit ->
            if (rows.isEmpty()) Text(stringResource(R.string.mi_empty))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(rows, key = { it.id }) { row ->
                    TextButton(
                        onClick = {
                            submit {
                                db.withTransaction {
                                    check(db.mangaDao().getMangaById(row.id) == row)
                                    db.transfers().update(row.copy(favorite = true))
                                    db.transfers().retain(Retained(row.id, false))
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.mi_return, row.displayTitle(), row.source))
                    }
                }
            }
        }
}
