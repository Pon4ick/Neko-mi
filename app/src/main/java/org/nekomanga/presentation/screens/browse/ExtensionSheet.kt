package org.nekomanga.presentation.screens.browse

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.transform.Transformation
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.ExtensionIndex
import org.nekomanga.data.extensions.ExtensionPackage
import org.nekomanga.data.extensions.ExtensionUpdateWorker
import org.nekomanga.data.extensions.repositoryName
import org.nekomanga.presentation.components.PullRefresh
import org.nekomanga.presentation.components.ToolTipButton
import org.nekomanga.presentation.components.VerticalFastScroller
import org.nekomanga.presentation.components.dialog.ConfirmationDialog
import org.nekomanga.presentation.screens.LoadingScreen
import org.nekomanga.presentation.theme.Size

@Composable
internal fun ExtensionSheet(openCatalog: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs =
        remember(context) {
            context.getSharedPreferences("extension_repositories", Context.MODE_PRIVATE)
        }
    var urls by remember {
        mutableStateOf(prefs.getStringSet("urls", emptySet()).orEmpty().toSortedSet().toSet())
    }
    fun save(updated: Set<String>) {
        prefs.edit { putStringSet("urls", updated) }
        ExtensionUpdateWorker.schedule(context)
        urls = updated
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val url = selected
    val names = remember { mutableStateMapOf<String, String>() }
    val logos = remember { mutableStateMapOf<String, String>() }
    val catalogs = remember { mutableStateMapOf<String, List<ExtensionPackage>>() }
    val failures = remember { mutableStateMapOf<String, Int>() }
    var loading by remember { mutableStateOf(true) }
    var repositoriesReady by remember { mutableStateOf(false) }
    var refreshRepositories by remember { mutableStateOf(false) }
    fun name(address: String) =
        names[address] ?: prefs.getString("name:$address", null) ?: repositoryName(address)
    fun metadata(address: String, title: String?, icon: String?) {
        if (title != null) names[address] = title
        if (icon != null) logos[address] = icon
        prefs.edit {
            if (title != null) putString("name:$address", title)
            if (icon != null) putString("icon:$address", icon)
        }
    }
    // Older installs saved only the URL. Read each missing inline description once.
    val missing =
        remember(urls) {
            urls.filterTo(mutableSetOf()) {
                !it.endsWith("/index.min.json") && !prefs.contains("name:$it")
            }
        }
    val requested = if (url != null) setOf(url) else urls
    val revisions = remember { mutableMapOf<String, Int>() }
    LaunchedEffect(requested, url, refresh) {
        loading = true
        for (address in requested) {
            val legacy = address.endsWith("/index.min.json")
            if (
                legacy &&
                    (refreshRepositories ||
                        (url != null && refresh > 0) ||
                        !prefs.contains("name:$address"))
            ) {
                ExtensionIndex.legacyMetadata(address)?.let { metadata(address, it.name, it.icon) }
            }
            if (url == null && !refreshRepositories && address !in missing) continue
            if (revisions[address] == refresh) continue
            failures.remove(address)
            try {
                val catalog = ExtensionIndex.fetchCatalog(address)
                if (address !in urls) {
                    if (selected != address) continue
                    save(urls + address)
                }
                catalogs[address] = catalog.packages
                revisions[address] = refresh
                if (!address.endsWith("/index.min.json"))
                    metadata(address, catalog.name ?: repositoryName(address), catalog.icon)
            } catch (_: IOException) {
                failures[address] = R.string.mi_repo_network
            } catch (_: IllegalArgumentException) {
                failures[address] = R.string.mi_repo_format
            }
        }
        loading = false
        if (url == null) repositoriesReady = true
        refreshRepositories = false
    }
    var showLocal by rememberSaveable { mutableStateOf(false) }
    ExtensionWindow(
        if (showLocal) stringResource(R.string.mi_local_repository)
        else url?.let(::name) ?: stringResource(R.string.mi_repositories),
        back = {
            when {
                showLocal -> showLocal = false
                url != null -> selected = null
                else -> onClose()
            }
        },
    ) {
        val actions = rememberExtensionActions(openCatalog)
        val local =
            remember(actions.packages, actions.origins) {
                localCatalog(actions.packages.values, actions.origins)
            }
        if (showLocal) {
            LaunchedEffect(actions.scanning, local) {
                if (!actions.scanning && local.isEmpty()) showLocal = false
            }
            val entries = local
            RepositoryCatalog(null, entries, actions, actions.refreshing, null, actions.rescan)
            return@ExtensionWindow
        }
        if (url != null) {
            if (catalogs[url] == null && failures[url] == null) {
                LoadingScreen()
                return@ExtensionWindow
            }
            val entries =
                remember(url, catalogs[url], actions.packages, actions.origins) {
                    val catalog = catalogs[url]
                    val listed = catalog.orEmpty().mapTo(hashSetOf()) { it.id }
                    val missing =
                        actions.packages.values.filter {
                            actions.origins[it.id] == url && it.id !in listed
                        }
                    if (missing.isEmpty()) catalog?.map { CatalogEntry(it) }
                    else
                        (catalog.orEmpty().map { CatalogEntry(it) } +
                                missing.map { CatalogEntry(it) })
                            .sortedBy { it.name.lowercase() }
                }
            RepositoryCatalog(url, entries, actions, loading, failures[url]) {
                if (!loading) {
                    loading = true
                    refresh++
                }
            }
            return@ExtensionWindow
        }
        if (!repositoriesReady || actions.scanning) {
            LoadingScreen()
            return@ExtensionWindow
        }
        PullRefresh(
            isRefreshing = loading || actions.refreshing,
            onRefresh = {
                if (!loading && !actions.refreshing) {
                    actions.rescan()
                    refreshRepositories = true
                    loading = true
                    refresh++
                }
            },
        ) {
            Repositories(
                urls,
                failures,
                ::name,
                { logos[it] ?: prefs.getString("icon:$it", null) },
                actions.local,
                local.size,
                { showLocal = true },
                { selected = it },
            ) { address ->
                actions.forgetRepository(address)
                save(urls - address)
                catalogs.remove(address)
                failures.remove(address)
                revisions.remove(address)
                names.remove(address)
                logos.remove(address)
                prefs.edit {
                    remove("name:$address")
                    remove("icon:$address")
                }
            }
        }
    }
}

@Composable
private fun Repositories(
    urls: Set<String>,
    failures: Map<String, Int>,
    name: (String) -> String,
    icon: (String) -> String?,
    local: () -> Unit,
    localCount: Int,
    openLocal: () -> Unit,
    open: (String) -> Unit,
    remove: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().sourceEdgeStretch(stretchTop = false),
        overscrollEffect = null,
        verticalArrangement = Arrangement.spacedBy(Size.tiny),
    ) {
        item {
            Column(
                Modifier.padding(Size.small),
                verticalArrangement = Arrangement.spacedBy(Size.small),
            ) {
                Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.mi_add_repository))
                }
                OutlinedButton(onClick = local, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.mi_local))
                }
            }
        }
        if (localCount > 0)
            item(key = "local") {
                ExtensionCard(0, 1) {
                    ListItem(
                        colors = extensionRowColors(),
                        modifier = Modifier.clickable(onClick = openLocal),
                        leadingContent = { ExtensionLogo(null) },
                        headlineContent = { Text(stringResource(R.string.mi_local_repository)) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    R.string.mi_group_count,
                                    stringResource(R.string.mi_installed_locally),
                                    localCount,
                                ),
                            )
                        },
                    )
                }
            }
        if (urls.isEmpty() && localCount == 0)
            item { ExtensionNotice(stringResource(R.string.mi_no_repositories)) }
        items(urls.toList(), key = { it }) { address ->
            ExtensionCard(0, 1) {
                ListItem(
                    colors = extensionRowColors(),
                    modifier = Modifier.clickable { open(address) },
                    leadingContent = { ExtensionLogo(icon(address), repository = true) },
                    headlineContent = {
                        Text(name(address), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        val error = failures[address]
                        if (error != null)
                            Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                        else Text(address, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = {
                        ToolTipButton(
                            toolTipLabel = stringResource(R.string.remove),
                            icon = Icons.Outlined.Delete,
                            onClick = { removing = address },
                        )
                    },
                )
            }
        }
    }
    removing?.let { address ->
        ConfirmationDialog(
            title = stringResource(R.string.remove),
            body = "${name(address)}\n$address",
            confirmButton = stringResource(R.string.remove),
            onDismiss = { removing = null },
            onConfirm = { remove(address) },
        )
    }
    if (adding) {
        val normalized = ExtensionIndex.canonicalUrl(input)
        val error =
            when {
                input.isBlank() -> null
                normalized == null -> R.string.mi_repo_invalid
                normalized in urls -> R.string.mi_repo_duplicate
                else -> null
            }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.mi_add_repository)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Size.small),
                ) {
                    Text(stringResource(R.string.mi_repo_help))
                    OutlinedTextField(
                        input,
                        { input = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.mi_repo_url)) },
                        isError = error != null,
                    )
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    enabled = normalized != null && error == null,
                    onClick = {
                        adding = false
                        normalized?.let(open)
                    },
                ) {
                    Text(stringResource(R.string.add))
                }
            },
            dismissButton = {
                TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

// Launcher icons often include a transparent margin inside the image itself.
private object TrimLogoPadding : Transformation() {
    override val cacheKey = "TrimLogoPadding-v2"

    override suspend fun transform(input: Bitmap, size: coil3.size.Size): Bitmap {
        if (!input.hasAlpha()) return input
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        // Ignore faint shadows and measure each edge independently.
        for (y in 0 until height) {
            val start = y * width
            for (x in 0 until width) {
                if ((pixels[start + x] ushr 24) < 48) continue
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = y
            }
        }
        if (right < left) return input
        return Bitmap.createBitmap(input, left, top, right - left + 1, bottom - top + 1)
    }
}

@Composable
private fun ExtensionLogo(
    url: String?,
    repository: Boolean = false,
    local: ExtensionIdentity? = null,
) {
    val context = LocalContext.current
    val bitmap =
        if (local == null) null
        else
            key(local) {
                produceState<Bitmap?>(null) {
                        value =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    context.packageManager
                                        .getApplicationIcon(local.id)
                                        .toBitmap(128, 128)
                                }
                                    .getOrNull()
                            }
                    }
                    .value
            }
    Surface(
        Modifier.size(Size.huge),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            val model = bitmap ?: url
            var failed by remember(model) { mutableStateOf(false) }
            if (model == null || failed)
                Icon(if (repository) Icons.Outlined.Public else Icons.Outlined.Extension, null)
            else
                AsyncImage(
                    model =
                        with(LocalContext.current) {
                            val px = with(LocalDensity.current) { Size.huge.roundToPx() }
                            remember(this, model, px) {
                                ImageRequest.Builder(this)
                                    .data(model)
                                    .size(px, px)
                                    .transformations(TrimLogoPadding)
                                    .build()
                            }
                        },
                    contentScale = ContentScale.Crop,
                    contentDescription = null,
                    modifier = Modifier.size(Size.huge),
                    onError = { failed = true },
                )
        }
    }
}

internal fun localCatalog(
    packages: Collection<ExtensionIdentity>,
    origins: Map<String, String> = emptyMap(),
) =
    packages
        .filterNot { it.id in origins }
        .map { CatalogEntry(it) }
        .sortedBy { it.name.lowercase() }

internal data class CatalogEntry
internal constructor(
    val id: String,
    val name: String,
    val language: String,
    val remote: ExtensionPackage?,
) {
    constructor(pkg: ExtensionPackage) : this(pkg.id, pkg.name, pkg.language, pkg)

    constructor(
        local: ExtensionIdentity,
    ) : this(local.id, local.name, local.packageLanguage(), null)
}

// Reading the package namespace does not execute untrusted extension code.
private fun ExtensionIdentity.packageLanguage(): String {
    val namespace = id.substringAfter(".extension.", "").substringBeforeLast('.', "")
    return namespace.takeIf {
        it == "all" || it == "multi" || it.length == 2 && it.all { c -> c in 'a'..'z' }
    } ?: "und"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepositoryCatalog(
    url: String?,
    packages: List<CatalogEntry>?,
    actions: ExtensionActions,
    loading: Boolean,
    error: Int?,
    refresh: () -> Unit,
) {
    var query by rememberSaveable(url) { mutableStateOf("") }
    var language by rememberSaveable(url) { mutableStateOf<String?>(null) }
    if (actions.scanning) {
        LoadingScreen()
        return
    }
    ExtensionSearch(query, { query = it })
    val options = remember { org.nekomanga.data.extensions.MiOptions() }
    val preferred = androidx.compose.ui.platform.LocalConfiguration.current.locales.toLanguageTags()
    val indexed =
        remember(packages, preferred, actions.packages, actions.origins) {
            val languages = preferred.split(',').map { it.substringBefore('-').lowercase() }
            val restrict = options.languagesOnly.get()
            val showUnavailable = options.unavailable.get()
            packages
                .orEmpty()
                .map { pkg ->
                    pkg to
                        pkg.language
                            .split(',')
                            .map {
                                it.trim().lowercase().let { code ->
                                    if (code == "all") "multi" else code
                                }
                            }
                            .distinct()
                }
                .filter { (entry, codes) ->
                    val local = actions.packages[entry.id]
                    val remote = entry.remote
                    val unavailable =
                        when {
                            local == null -> false
                            remote == null -> entry.id in actions.origins
                            else ->
                                local.code != remote.code ||
                                    (remote.signer != null &&
                                        !local.signer.equals(remote.signer, true))
                        }
                    (showUnavailable || !unavailable) &&
                        (!restrict ||
                            codes.any {
                                it == "multi" || it == "und" || it.substringBefore('-') in languages
                            })
                }
        }
    val languages = remember(indexed) { indexed.flatMap { it.second }.distinct().sorted() }
    LaunchedEffect(languages) {
        if (packages != null && language?.let { it !in languages } == true) language = null
    }
    if (languages.isNotEmpty()) LanguageFilters(languages, language) { language = it }
    val sections =
        remember(query, indexed, language, actions.packages, actions.origins, url) {
            val q = query.trim()
            indexed
                .filter { (pkg, codes) ->
                    (language?.let { it in codes } != false) &&
                        (q.isEmpty() ||
                            pkg.name.contains(q, true) ||
                            pkg.id.contains(q, true) ||
                            codes.any { it.equals(q, true) })
                }
                .groupBy { (entry, _) ->
                    when {
                        entry.id !in actions.packages -> R.string.mi_available
                        entry.id !in actions.origins -> R.string.mi_installed_locally
                        actions.origins[entry.id] == url -> R.string.mi_installed
                        else -> R.string.mi_installed_elsewhere
                    }
                }
                .mapValues { (_, rows) ->
                    rows
                        .groupBy(
                            { language ?: it.second.singleOrNull() ?: "multi" },
                            { it.first },
                        )
                        .toSortedMap()
                }
        }
    PullRefresh(isRefreshing = loading, onRefresh = { if (!loading) refresh() }) {
        key(query, language) {
            val listState = rememberLazyListState()
            VerticalFastScroller(listState = listState, modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().sourceEdgeStretch(stretchTop = false),
                    overscrollEffect = null,
                    verticalArrangement = Arrangement.spacedBy(Size.small),
                ) {
                    if (error != null)
                        item {
                            ExtensionNotice("${stringResource(error)}\n$url", error = true) {
                                TextButton(onClick = refresh) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }
                    if (packages == null) return@LazyColumn
                    for (title in
                        listOf(
                            R.string.mi_installed,
                            R.string.mi_installed_locally,
                            R.string.mi_installed_elsewhere,
                            R.string.mi_available,
                        )) {
                        val group = sections[title] ?: continue
                        item(key = title, contentType = "section") {
                            Text(
                                stringResource(
                                    R.string.mi_group_count,
                                    stringResource(title),
                                    group.values.sumOf { it.size },
                                ),
                                Modifier.padding(Size.small),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        group.forEach { (code, entries) ->
                            item(key = "$title:$code", contentType = "language") {
                                Text(
                                    stringResource(
                                        R.string.mi_group_count,
                                        if (code == "multi")
                                            stringResource(R.string.mi_multi_language)
                                        else code.uppercase(),
                                        entries.size,
                                    ),
                                    Modifier.padding(horizontal = Size.small),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            items(entries, key = { it.id }, contentType = { "package" }) { pkg ->
                                ExtensionPackageCard(actions, url, pkg, actions.packages[pkg.id])
                            }
                        }
                    }
                    if (sections.isEmpty())
                        item { ExtensionNotice(stringResource(R.string.mi_empty)) }
                }
            }
        }
    }
}

@Composable
private fun ExtensionPackageCard(
    actions: ExtensionActions,
    url: String?,
    entry: CatalogEntry,
    installed: ExtensionIdentity?,
) {
    val pkg = entry.remote
    val download = if (url != null && pkg != null) ({ actions.download(url, pkg) }) else null
    val mismatch =
        installed != null && pkg?.signer != null && !installed.signer.equals(pkg.signer, true)
    val update = installed != null && pkg != null && installed.code < pkg.code && !mismatch
    val status =
        when {
            installed == null -> null
            mismatch -> R.string.mi_mismatch
            installed.id !in actions.trusted -> R.string.mi_disabled
            else -> null
        }
    ExtensionCard(0, 1) {
        ListItem(
            colors = extensionRowColors(),
            modifier =
                Modifier.combinedClickable(
                        onLongClickLabel = stringResource(R.string.mi_extension_details),
                        onLongClick = installed?.let { { actions.review(it) } },
                        onClick = {
                            when {
                                mismatch -> actions.signerMismatch()
                                installed != null -> actions.open(installed)
                                else -> download?.invoke()
                            }
                        },
                    )
                    .padding(vertical = Size.small),
            leadingContent = {
                ExtensionLogo(pkg?.icon, local = if (pkg == null) installed else null)
            },
            headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Column {
                    val version =
                        if (update) "${installed?.version} → ${pkg?.version}"
                        else installed?.version ?: pkg?.version
                    Text(
                        "$version · ${entry.language.uppercase()}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (status != null)
                        Text(
                            stringResource(status),
                            style = MaterialTheme.typography.labelMedium,
                            color =
                                if (mismatch) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (download != null && (installed == null || update))
                        ToolTipButton(
                            toolTipLabel =
                                stringResource(
                                    if (update) R.string.update else R.string.install,
                                ),
                            icon = Icons.Outlined.Download,
                            onClick = download,
                        )
                    if (installed != null)
                        ToolTipButton(
                            toolTipLabel = stringResource(R.string.mi_uninstall),
                            icon = Icons.Outlined.Delete,
                            onClick = { actions.remove(installed) },
                        )
                }
            },
        )
    }
}
