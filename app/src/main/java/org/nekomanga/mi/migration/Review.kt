package org.nekomanga.mi.migration

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.*
import org.nekomanga.R
import org.nekomanga.presentation.theme.Size

@Composable
internal fun Choice(label: Int, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Size.huge)
            .toggleable(value, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Size.small),
    ) {
        Checkbox(value, null)
        Text(stringResource(label))
    }
}

internal class ReviewBlocked(@StringRes val reason: Int) : IllegalStateException()

@Composable
internal fun <T : Any> Review(
    title: Int,
    error: Int,
    close: () -> Unit,
    load: suspend () -> T,
    body: @Composable ColumnScope.(T, (suspend () -> Unit) -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<T?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        try {
            preview = withContext(Dispatchers.IO) { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = (e as? ReviewBlocked)?.reason ?: error
        }
    }
    val submit: (suspend () -> Unit) -> Unit = { action ->
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { action() }
                    done = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    preview = null
                    failure = (e as? ReviewBlocked)?.reason ?: error
                } finally {
                    busy = false
                }
            }
        }
    }
    when {
        done || failure != null ->
            AlertDialog(
                onDismissRequest = close,
                title = { Text(stringResource(title)) },
                text = {
                    Text(stringResource(if (done) R.string.mi_transfer_done else failure ?: error))
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (done) close()
                            else {
                                failure = null
                                attempt++
                            }
                        },
                    ) {
                        Text(stringResource(if (done) android.R.string.ok else R.string.retry))
                    }
                },
                dismissButton = {
                    if (failure != null)
                        TextButton(onClick = close) {
                            Text(stringResource(android.R.string.cancel))
                        }
                },
            )
        else ->
            ModalBottomSheet(
                onDismissRequest = close,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = Size.medium)
                        .navigationBarsPadding()
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(Size.small),
                ) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
                    val data = preview
                    if (data == null || busy)
                        Box(
                            Modifier.fillMaxWidth().padding(Size.large),
                            contentAlignment = Alignment.Center,
                        ) {
                            ContainedLoadingIndicator()
                        }
                    else body(data, submit)
                    TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) }
                }
            }
    }
}
