package org.nekomanga.presentation.screens.settings.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.mi.health.HealthBadge
import org.nekomanga.mi.health.HealthProgress
import org.nekomanga.mi.health.SourceHealth
import org.nekomanga.mi.health.catalogProbe
import org.nekomanga.presentation.components.dialog.ConfirmationDialog
import org.nekomanga.presentation.screens.browse.BrowseSource
import org.nekomanga.presentation.screens.browse.CatalogRuntime
import org.nekomanga.presentation.screens.browse.ExtensionFailures
import org.nekomanga.presentation.screens.browse.activeCatalogs
import org.nekomanga.presentation.theme.Size

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SourceTools(tool: Int, dismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var loading by remember(tool) { mutableStateOf(true) }
    var sources by remember(tool) { mutableStateOf(emptyList<BrowseSource>()) }
    var trusted by remember(tool) { mutableStateOf(emptyList<ExtensionIdentity>()) }
    var revoke by remember { mutableStateOf<ExtensionIdentity?>(null) }
    val monitor = remember { SourceHealth.monitor(context) }
    val health by monitor.state.collectAsStateWithLifecycle()
    val errors by ExtensionFailures.history.collectAsState()
    LaunchedEffect(tool) {
        when (tool) {
            R.string.mi_manage_trust ->
                trusted =
                    withContext(Dispatchers.IO) {
                        ExtensionInstaller(context)
                            .installed()
                            .filter(ExtensionTrust(context)::allows)
                    }
            R.string.mi_probe,
            R.string.mi_clear_source -> {
                sources =
                    withContext(Dispatchers.IO) {
                        val disabled = SourceOptions(context).disabled
                        context.activeCatalogs(emptyList()).filter {
                            tool != R.string.mi_probe || it.key !in disabled
                        }
                    }
                if (tool == R.string.mi_probe) {
                    loading = false
                    withContext(Dispatchers.IO) {
                        monitor.bulk(sources.map { catalogProbe(it.key, it.source) })
                    }
                }
            }
        }
        loading = false
    }
    revoke?.let { entry ->
        ConfirmationDialog(
            title = stringResource(R.string.mi_revoke),
            body = stringResource(R.string.mi_revoke_prompt, entry.name),
            onDismiss = { revoke = null },
            onConfirm = {
                ExtensionTrust(context).revoke(entry)
                trusted = trusted - entry
                CatalogRuntime.clear()
                revoke = null
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(tool)) },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) } },
        text = {
            if (loading) ContainedLoadingIndicator()
            else
                LazyColumn(Modifier.fillMaxWidth()) {
                    if (tool == R.string.mi_probe) item { HealthProgress(health, monitor) }
                    if (
                        trusted.isEmpty() &&
                            sources.isEmpty() &&
                            (tool != R.string.mi_errors || errors.isEmpty())
                    ) {
                        item { Text(stringResource(R.string.mi_empty_list)) }
                    }
                    if (tool == R.string.mi_errors) {
                        items(errors) { error ->
                            Text(
                                "${DateFormat.getTimeInstance().format(Date(error.time))} · ${error.source} · ${error.kind}",
                                Modifier.padding(vertical = Size.small),
                            )
                        }
                    }
                    items(trusted, key = { it.id }) { entry ->
                        ListItem(
                            headlineContent = { Text(entry.name) },
                            supportingContent = { Text(entry.id) },
                            trailingContent = {
                                TextButton(onClick = { revoke = entry }) {
                                    Text(stringResource(R.string.mi_revoke))
                                }
                            },
                        )
                    }
                    items(sources, key = { it.key }) { source ->
                        if (tool == R.string.mi_clear_source) {
                            ListItem(
                                headlineContent = { Text(source.label) },
                                modifier =
                                    Modifier.clickable {
                                        CatalogRuntime.clear(source.key)
                                        Toast.makeText(
                                                context,
                                                R.string.mi_cleared,
                                                Toast.LENGTH_SHORT,
                                            )
                                            .show()
                                    },
                            )
                        } else {
                            ListItem(
                                headlineContent = { Text(source.label) },
                                supportingContent = {
                                    HealthBadge(health, source.key)
                                },
                            )
                        }
                    }
                }
        },
    )
}
