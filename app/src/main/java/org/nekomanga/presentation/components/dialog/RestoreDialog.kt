package org.nekomanga.presentation.components.dialog

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.kanade.tachiyomi.data.backup.BackupFileValidator
import jp.wasabeef.gap.Gap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.presentation.theme.Size

/** Dialog for restoring backup */
@Composable
fun RestoreDialog(uri: Uri, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    val validation =
        key(uri) {
            produceState<Result<BackupFileValidator.Results>?>(null) {
                    value =
                        try {
                            Result.success(
                                withContext(Dispatchers.IO) {
                                    BackupFileValidator().validate(context, uri)
                                },
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                }
                .value
        }
    val results = validation?.getOrNull()

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(Size.tiny),
        title = { Text(text = stringResource(id = R.string.restore_backup)) },
        text = {
            Column {
                if (validation == null) ContainedLoadingIndicator()
                else if (results == null) Text(stringResource(R.string.invalid_backup_file))
                else if (results.missingSupportedEntries) {
                    Gap(Size.small)
                    Text(stringResource(R.string.mi_backup_unsupported))
                } else Text(stringResource(R.string.restore_neko))
                if (results != null && results.missingTrackers.isNotEmpty()) {
                    Gap(Size.small)
                    Text(text = stringResource(id = R.string.restore_missing_trackers))
                    results.missingTrackers.forEach { tracker ->
                        Gap(Size.tiny)
                        Text(text = "- $tracker")
                    }
                }

                Gap(Size.tiny)
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = results?.missingSupportedEntries == false,
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) {
                Text(text = stringResource(id = R.string.restore))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(id = R.string.cancel)) }
        },
    )
}
