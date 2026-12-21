package org.nekomanga.presentation.screens.browse

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.tachiyomi.source.Source
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionArchive
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionPackage
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.InstallOutcome
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.data.extensions.installOutcome
import org.nekomanga.data.extensions.sourceKey
import org.nekomanga.presentation.theme.Size

internal data class ExtensionActions(
    val packages: Map<String, ExtensionIdentity>,
    val review: (ExtensionIdentity) -> Unit,
    val remove: (ExtensionIdentity) -> Unit,
    val signerMismatch: () -> Unit,
    val local: () -> Unit,
    val trusted: Set<String>,
    val scanning: Boolean,
    val rescan: () -> Unit,
    val refreshing: Boolean,
    val origins: Map<String, String>,
    val forgetRepository: (String) -> Unit,
    val download: (String, ExtensionPackage) -> Unit,
)

private sealed interface Panel {
    data class Message(val text: Int) : Panel

    data class Review(val identity: ExtensionIdentity) : Panel

    data class Removal(val identity: ExtensionIdentity, val names: List<String>) : Panel

    data class Transfer(val name: String, val waiting: Boolean = true, val percent: Int? = null) :
        Panel

    data class Sources(val identity: ExtensionIdentity, val sources: List<Source>) : Panel
}

// Updates retain the origin, but reinstalling even the same APK starts a new installation.
internal val ExtensionIdentity.originKey
    get() = "$id:$signer:$firstInstallTime"

internal fun installedOrigins(entries: Collection<ExtensionIdentity>, saved: Map<String, *>) =
    entries
        .mapNotNull { entry ->
            (saved[entry.originKey] as? String)?.let { entry.id to it }
        }
        .toMap()

@Composable
internal fun rememberExtensionActions(): ExtensionActions {
    val context = LocalContext.current
    val installer = remember(context) { ExtensionInstaller(context.applicationContext) }
    val trust = remember(context) { ExtensionTrust(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf<Panel?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var packages by remember { mutableStateOf(emptyMap<String, ExtensionIdentity>()) }
    var scanning by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var trusted by remember { mutableStateOf(emptySet<String>()) }
    val originStore =
        remember(context) {
            context.getSharedPreferences("extension_origins", Context.MODE_PRIVATE)
        }
    var origins by remember { mutableStateOf(emptyMap<String, String>()) }
    var pendingRepository by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var previous by rememberSaveable { mutableStateOf<String?>(null) }
    var result by rememberSaveable { mutableStateOf<Int?>(null) }
    var prompt by rememberSaveable { mutableStateOf<String?>(null) }
    val launchInstall =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            result = it.resultCode
            revision++
        }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (
                        !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) ||
                            intent.action != Intent.ACTION_PACKAGE_REMOVED
                    )
                        revision++
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(owner, installer, revision) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val entries = withContext(Dispatchers.IO) { installer.installed() }
            trust.reconcile(entries)
            val saved = originStore.all
            val active = entries.mapTo(mutableSetOf()) { it.originKey }
            val obsolete = saved.keys - active
            if (obsolete.isNotEmpty()) originStore.edit { obsolete.forEach { remove(it) } }
            origins = installedOrigins(entries, saved)
            packages = entries.associateBy { it.id }
            trusted = entries.filter(trust::allows).map { it.id }.toSet()
            scanning = false
            refreshing = false
            val current = panel
            if (current is Panel.Sources && current.identity !in entries) panel = null
            if (current is Panel.Review && current.identity !in entries) panel = null
            val expected = pending
            val outcome = result
            if (expected != null && outcome != null) {
                pending = null
                result = null
                val match = packages[expected.substringBefore(':')]
                val status =
                    installOutcome(
                        expected,
                        previous,
                        outcome,
                        match,
                        match != null && match.id in trusted,
                    )
                when (status) {
                    InstallOutcome.Installed,
                    InstallOutcome.NeedsTrust -> {
                        val entry = requireNotNull(match)
                        if (previous == null && pendingRepository != null) {
                            originStore.edit { putString(entry.originKey, pendingRepository) }
                            origins = installedOrigins(entries, originStore.all)
                        }
                        Toast.makeText(context, R.string.mi_install_success, Toast.LENGTH_SHORT)
                            .show()
                        if (status == InstallOutcome.NeedsTrust) prompt = expected
                    }
                    InstallOutcome.Cancelled ->
                        Toast.makeText(context, R.string.mi_cancelled, Toast.LENGTH_SHORT).show()
                    InstallOutcome.Failed -> panel = Panel.Message(R.string.mi_install_error)
                }
                pendingRepository = null
            }
        }
    }
    fun dismiss() {
        job?.cancel()
        panel = null
    }
    fun runTask(failure: Int = R.string.mi_invalid_apk, work: suspend () -> Panel) {
        job?.cancel()
        panel = Panel.Message(R.string.mi_inspect)
        job = scope.launch {
            panel =
                try {
                    withContext(Dispatchers.IO) { work() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    Panel.Message(R.string.mi_repo_network)
                } catch (_: Exception) {
                    Panel.Message(failure)
                } catch (_: LinkageError) {
                    Panel.Message(R.string.mi_failed_load)
                }
        }
    }
    fun install(
        name: String?,
        repository: String? = null,
        prepare: suspend ((Int?) -> Unit) -> ExtensionArchive,
    ) {
        if (job?.isActive == true || pending != null) return
        panel = Panel.Transfer(name.orEmpty())
        job = scope.launch {
            try {
                val apk =
                    withContext(Dispatchers.IO) {
                        var last = -1
                        prepare { percent ->
                            if (last != percent) {
                                last = percent ?: -1
                                val next = Panel.Transfer(name.orEmpty(), false, percent)
                                launch(Dispatchers.Main.immediate) { panel = next }
                            }
                        }
                    }
                panel = null
                previous = packages[apk.identity.id]?.installKey
                pendingRepository = repository
                pending = apk.identity.installKey
                result = null
                launchInstall.launch(installer.installIntent(apk))
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                panel =
                    Panel.Message(
                        if (name == null) R.string.mi_invalid_apk else R.string.mi_download_failed,
                    )
            } catch (_: Exception) {
                panel =
                    Panel.Message(
                        if (pending == null) R.string.mi_invalid_apk
                        else R.string.mi_install_failed,
                    )
                pending = null
            }
        }
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) install(null) { installer.local(uri) }
        }
    fun requestRemoval(id: ExtensionIdentity) {
        prompt = null
        runTask(R.string.mi_delete_failed) {
            val names =
                if (!trust.allows(id)) emptyList()
                else
                    try {
                        installer.discover(id).map { "• ${it.name} · ${it.lang.uppercase()}" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    } catch (_: LinkageError) {
                        emptyList()
                    }
            Panel.Removal(id, names)
        }
    }
    fun uninstall(id: ExtensionIdentity) {
        dismiss()
        prompt = null
        try {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", id.id, null)),
            )
        } catch (_: ActivityNotFoundException) {
            panel = Panel.Message(R.string.mi_delete_failed)
        } catch (_: SecurityException) {
            panel = Panel.Message(R.string.mi_delete_failed)
        }
    }
    fun load(id: ExtensionIdentity, persist: Boolean) {
        prompt = null
        if (persist) {
            trust.remember(id)
            trusted = trusted + id.id
        }
        runTask(R.string.mi_failed_load) { Panel.Sources(id, installer.discover(id)) }
    }
    val state = panel
    val review =
        (state as? Panel.Review)?.identity
            ?: packages.values.firstOrNull { it.installKey == prompt }
    if (pending != null || state is Panel.Transfer || state is Panel.Message) {
        val busy =
            pending != null ||
                state is Panel.Transfer ||
                (state as? Panel.Message)?.text == R.string.mi_inspect
        val percent = (state as? Panel.Transfer)?.percent
        fun close() {
            if (pending != null) return
            if (state is Panel.Transfer)
                Toast.makeText(context, R.string.mi_cancelled, Toast.LENGTH_SHORT).show()
            dismiss()
        }
        AlertDialog(
            onDismissRequest = ::close,
            title = {
                Text(
                    (state as? Panel.Transfer)?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.mi_extensions),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Size.small)) {
                    Text(
                        when {
                            state is Panel.Message -> stringResource(state.text)
                            state !is Panel.Transfer -> stringResource(R.string.mi_installing)
                            state.name.isEmpty() -> stringResource(R.string.mi_inspect)
                            state.waiting -> stringResource(R.string.mi_waiting)
                            percent == null -> stringResource(R.string.mi_downloading)
                            else -> stringResource(R.string.mi_progress, percent)
                        },
                    )
                    if (percent != null)
                        LinearWavyProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    else if (busy) ContainedLoadingIndicator()
                }
            },
            confirmButton = {
                if (pending == null)
                    TextButton(onClick = ::close) {
                        Text(stringResource(if (busy) R.string.cancel else R.string.ok))
                    }
            },
        )
    } else if (state is Panel.Removal) {
        val id = state.identity
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(R.string.mi_uninstall)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Size.small),
                ) {
                    Text(
                        stringResource(
                            if (state.names.isEmpty()) R.string.mi_remove_all_sources
                            else R.string.mi_remove_package,
                            id.name,
                            id.id,
                        ),
                    )
                    state.names.forEach { Text(it) }
                }
            },
            dismissButton = {
                TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) }
            },
            confirmButton = {
                TextButton(enabled = packages[id.id] == id, onClick = { uninstall(id) }) {
                    Text(
                        stringResource(R.string.mi_uninstall),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    } else if (review != null) {
        val id = review
        val approved = id.id in trusted
        AlertDialog(
            onDismissRequest = {
                prompt = null
                dismiss()
            },
            title = { Text(id.name) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Size.small),
                ) {
                    SelectionContainer {
                        Text(
                            stringResource(
                                R.string.mi_identity,
                                id.id,
                                id.version,
                                id.code,
                                id.signer,
                            ),
                        )
                    }
                    if (approved) {
                        Text(stringResource(R.string.mi_trusted_note))
                        TextButton(
                            onClick = {
                                trust.revoke(id)
                                trusted = trusted - id.id
                                dismiss()
                            },
                        ) {
                            Text(stringResource(R.string.mi_revoke))
                        }
                    } else {
                        Text(
                            stringResource(R.string.mi_load_warning),
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(stringResource(R.string.mi_trust_note))
                        if (state is Panel.Review)
                            TextButton(onClick = { load(id, false) }) {
                                Text(stringResource(R.string.mi_load_once))
                            }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { load(id, !approved) }) {
                    Text(
                        stringResource(if (approved) R.string.mi_sources else R.string.mi_remember),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { requestRemoval(id) }) {
                    Text(
                        stringResource(R.string.mi_uninstall),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    } else if (state is Panel.Sources) {
        ExtensionWindow(
            stringResource(R.string.mi_loaded),
            back = { panel = Panel.Review(state.identity) },
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                var selected by remember(state) { mutableStateOf<Source?>(null) }
                val disabled = remember(state) { SourceOptions(context).disabled }
                Column(verticalArrangement = Arrangement.spacedBy(Size.tiny)) {
                    state.sources.forEachIndexed { index, source ->
                        val enabled = state.identity.sourceKey(source.id) !in disabled
                        ExtensionCard(index, state.sources.size) {
                            ListItem(
                                colors = extensionRowColors(),
                                modifier =
                                    Modifier.clickable(enabled = enabled) {
                                        selected = source
                                    },
                                headlineContent = { Text(source.name) },
                                supportingContent = {
                                    Text("${source.lang.uppercase()} · ${source.id}")
                                },
                                trailingContent = {
                                    if (!enabled) Text(stringResource(R.string.mi_disabled))
                                },
                            )
                        }
                    }
                }
                selected?.let {
                    ExtensionCatalog(it, state.identity.sourceKey(it.id)) { selected = null }
                }
            }
        }
    }
    return ExtensionActions(
        packages = packages,
        review = { panel = Panel.Review(it) },
        remove = ::requestRemoval,
        signerMismatch = { panel = Panel.Message(R.string.mi_mismatch_info) },
        local = {
            picker.launch(
                arrayOf("application/vnd.android.package-archive", "application/octet-stream"),
            )
        },
        trusted = trusted,
        scanning = scanning,
        refreshing = refreshing,
        origins = origins,
        forgetRepository = { url ->
            val keys = originStore.all.filterValues { it == url }.keys
            originStore.edit { keys.forEach { remove(it) } }
            origins = origins.filterValues { it != url }
        },
        rescan = {
            refreshing = true
            revision++
        },
        download = { index, pkg ->
            install(pkg.name, index) { progress -> installer.download(index, pkg, progress) }
        },
    )
}
