package org.nekomanga.mi.appearance

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.nekomanga.R
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle
import org.nekomanga.presentation.screens.settings.Preference.PreferenceItem
import org.nekomanga.presentation.theme.Size

@Composable
internal fun interfaceFontPreference(): PreferenceItem.TextPreference {
    val mode by FontStore.mode.collectAsStateWithLifecycle()
    val active = InterfaceFont.entries.find { it.name == mode } ?: InterfaceFont.Neko
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) FontDialog(active) { open = false }
    return PreferenceItem.TextPreference(
        title = stringResource(R.string.mi_interface_font),
        subtitle = stringResource(active.label),
        onClick = { open = true },
    )
}

@Composable
private fun FontDialog(active: InterfaceFont, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by FontStore.saved.collectAsStateWithLifecycle()
    var selection by rememberSaveable { mutableStateOf(active) }
    var remove by rememberSaveable { mutableStateOf(false) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var candidate by remember(uri) { mutableStateOf<FontFile?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { result ->
            if (result != null) {
                error = null
                uri = result
                selection = InterfaceFont.Custom
                remove = false
            }
        }
    LaunchedEffect(context) { FontStore.load(context) }
    LaunchedEffect(uri) {
        val source = uri ?: return@LaunchedEffect
        try {
            FontStore.preview(context, source) { candidate = it }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            uri = null
            error = R.string.mi_font_error
        }
    }
    val loading = uri != null && candidate == null
    val custom = if (remove) null else candidate?.family ?: saved?.family
    val canApply = !loading && !saving && (selection != InterfaceFont.Custom || custom != null)
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(stringResource(R.string.mi_interface_font)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.mi_font_sample),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = selection.family(custom),
                    modifier = Modifier.padding(vertical = Size.small),
                )
                Column(Modifier.selectableGroup()) {
                    InterfaceFont.entries.forEach { option ->
                        val selected = option == selection
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = Size.huge)
                                .selectable(
                                    selected,
                                    enabled = !saving,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selection = option
                                        if (option == InterfaceFont.Custom) remove = false
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected, onClick = null)
                            Text(
                                stringResource(option.label),
                                Modifier.padding(start = Size.medium),
                            )
                        }
                    }
                }
                if (selection == InterfaceFont.Custom) {
                    TextButton(
                        enabled = !saving && !loading,
                        onClick = { picker.launch(arrayOf("*/*")) },
                    ) {
                        Text(stringResource(R.string.mi_font_choose))
                    }
                }
                if (loading || saving) ContainedLoadingIndicator()
                if (!remove && (saved != null || uri != null)) {
                    TextButton(
                        enabled = !saving,
                        onClick = {
                            uri = null
                            remove = true
                            error = null
                            if (selection == InterfaceFont.Custom) selection = InterfaceFont.Neko
                        },
                    ) {
                        Text(stringResource(R.string.mi_font_remove))
                    }
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canApply,
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            FontStore.apply(context, selection, candidate, remove)
                            dismiss()
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            error = R.string.mi_font_save_error
                        } finally {
                            saving = false
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = dismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
