package org.nekomanga.presentation.screens.browse

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.UserManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Velocity
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.toast
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.constants.MdConstants
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.data.extensions.sourceKey
import org.nekomanga.mi.health.Diagnostics
import org.nekomanga.mi.health.HealthBadge
import org.nekomanga.mi.health.HealthControls
import org.nekomanga.mi.health.HealthFilter
import org.nekomanga.mi.health.HealthOrder
import org.nekomanga.mi.health.HealthProgress
import org.nekomanga.mi.health.SourceHealth
import org.nekomanga.mi.health.catalogProbe
import org.nekomanga.mi.health.dexProbe
import org.nekomanga.presentation.components.FilterChipWrapper
import org.nekomanga.presentation.components.PullRefresh
import org.nekomanga.presentation.components.SearchableFilterGroup
import org.nekomanga.presentation.components.ToolTipButton
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.screens.Action
import org.nekomanga.presentation.screens.EmptyScreen
import org.nekomanga.presentation.screens.LoadingScreen
import org.nekomanga.presentation.theme.Size

internal data class SourceRow(
    val entry: ExtensionIdentity,
    val source: Source,
    val name: String = source.name,
    val language: String = source.lang.lowercase().ifBlank { "und" },
    val key: String = entry.sourceKey(source.id),
    val icon: Bitmap? = null,
    val removable: Boolean = false,
)

internal fun List<SourceRow>.groups(query: String, language: String?, excluded: Set<String>) =
    filter {
        it.key !in excluded &&
            (language == null || it.language == language) &&
            it.name.contains(query.trim(), true)
    }
    .sortedWith(compareBy({ it.language }, { it.name.lowercase() }, { it.key }))
    .groupBy { it.language }

internal fun List<SourceRow>.removalTargets(entry: ExtensionIdentity) = filter {
    it.entry == entry && it.removable
}

private fun Context.loadRows(
    installer: ExtensionInstaller,
    entry: ExtensionIdentity,
): List<SourceRow> {
    val app = packageManager.getApplicationInfo(entry.id, 0)
    val removable =
        app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) ==
            0 &&
            entry.id != packageName &&
            getSystemService(UserManager::class.java)
                ?.hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS) != true
    val icon = runCatching { app.loadIcon(packageManager).toBitmap(128, 128) }.getOrNull()
    return installer.discover(entry).map {
        SourceRow(entry, it, icon = icon, removable = removable)
    }
}

internal val LocalDexSettings = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun ExtensionSourcesSheet(
    targetKey: String? = null,
    onClose: () -> Unit,
    managingExtensions: Boolean,
    onOpen: (String) -> Unit,
    onManage: () -> Unit,
) {
    val host = LocalContext.current
    val context = host.applicationContext
    val owner = LocalLifecycleOwner.current
    val options = remember(context) { SourceOptions(context) }
    var rows by remember { mutableStateOf(emptyList<SourceRow>()) }
    var failures by remember { mutableStateOf(emptyList<String>()) }
    var loading by remember { mutableStateOf(true) }
    var ready by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }

    var removal by remember { mutableStateOf<ExtensionIdentity?>(null) }
    var disabled by remember { mutableStateOf(options.disabled) }
    var language by remember { mutableStateOf(if (targetKey == null) options.language else null) }
    var query by rememberSaveable { mutableStateOf("") }

    val openDex = LocalDexSettings.current

    var focus by rememberSaveable(targetKey) { mutableStateOf(targetKey) }
    LaunchedEffect(owner, context, managingExtensions, retry) {
        if (managingExtensions) return@LaunchedEffect
        val installer = ExtensionInstaller(context)
        val trust = ExtensionTrust(context)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            loading = true
            val found = mutableListOf<SourceRow>()
            val failed = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                val installed = installer.installed()
                trust.reconcile(installed)
                for (entry in installed.filter(trust::allows)) {
                    val sources =
                        try {
                            context.loadRows(installer, entry)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        } catch (_: LinkageError) {
                            emptyList()
                        }
                    if (sources.isEmpty()) failed.add(entry.id) else found.addAll(sources)
                }
            }
            rows = found
            failures = failed

            if (language != null && failed.isEmpty() && found.none { it.language == language }) {
                language = null
                options.language = null
            }
            ready = true
            loading = false
        }
    }
    val monitor = remember(context) { SourceHealth.monitor(context) }
    val health by monitor.state.collectAsStateWithLifecycle()
    val summary = stringResource(R.string.health_summary)
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(HealthFilter.ALL) }
    var order by rememberSaveable { mutableStateOf(HealthOrder.DEFAULT) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    selected?.let { id ->
        val row = rows.firstOrNull { it.key == id }
        if (row != null || id == MdConstants.name) {
            val probe = if (row == null) dexProbe else catalogProbe(id, row.source)
            Diagnostics(
                row?.name ?: MdConstants.name,
                probe,
                row?.source as? HttpSource,
                id !in disabled,
                health,
                { scope.launch(Dispatchers.IO) { monitor.check(probe) } },
                { selected = null },
            )
        }
    }
    fun probes() =
        listOf(dexProbe) +
            rows.filterNot { it.key in disabled }.map { catalogProbe(it.key, it.source) }
    LaunchedEffect(ready) {
        if (ready && MiOptions().healthOnOpen.get()) {
            val all = probes()
            withContext(Dispatchers.IO) { monitor.bulk(all) }
        }
    }
    ExtensionWindow(
        stringResource(R.string.mi_sources),
        onClose,
        actions = {
            if (!loading && health.batch == null)
                ToolTipButton(
                    toolTipLabel = stringResource(R.string.health_all),
                    icon = Icons.Outlined.Refresh,
                    onClick = {
                        val probes = probes()
                        scope.launch {
                            val before = monitor.state.value.readings
                            withContext(Dispatchers.IO) { monitor.bulk(probes) }
                            val after = monitor.state.value
                            val results = probes.mapNotNull { probe ->
                                after.readings[probe.key]?.takeIf { it !== before[probe.key] }
                            }
                            if (!after.offline && results.isNotEmpty())
                                host.toast(
                                    summary.format(
                                        results.size,
                                        results.count { it.status.available },
                                    ),
                                )
                        }
                    },
                )
            ToolTipButton(
                toolTipLabel = stringResource(R.string.mi_extensions),
                icon = Icons.Outlined.Extension,
                onClick = onManage,
            )
            HealthControls(filter, order, { filter = it }, { order = it }, monitor, health)
        },
    ) {
        if (rows.isNotEmpty()) {
            ExtensionSearch(query, { query = it }, R.string.mi_find_source)
            val languages = remember(rows) { rows.map { it.language }.distinct().sorted() }
            LanguageFilters(languages, language) {
                language = it
                options.language = it
            }
        }
        HealthProgress(health, monitor)
        val snapshot =
            remember(health.batch != null, if (health.batch == null) health.readings else null) {
                health.readings
            }
        val groups =
            remember(rows, query, language, filter, snapshot) {
                rows
                    .filter { filter.matches(snapshot[it.key]?.status) }
                    .groups(query, language, emptySet())
            }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (!ready) {
                LoadingScreen()
            } else
                PullRefresh(
                    isRefreshing = loading,
                    onRefresh = {
                        if (!loading) {
                            loading = true
                            retry++
                        }
                    },
                ) {
                    key(language, query) {
                        val state = rememberLazyListState()
                        val showDex =
                            language == null &&
                                MdConstants.name.contains(query.trim(), true) &&
                                filter.matches(snapshot[MdConstants.name]?.status)
                        val sorted = order != HealthOrder.DEFAULT
                        val listed =
                            if (!sorted) groups
                            else
                                mapOf(
                                    "" to
                                        buildList<SourceRow?> {
                                                if (showDex) add(null)
                                                addAll(groups.values.flatten())
                                            }
                                            .sortedBy {
                                                order.rank(snapshot[it?.key ?: MdConstants.name])
                                            },
                                )
                        LaunchedEffect(loading, groups, focus) {
                            val wanted = focus ?: return@LaunchedEffect
                            if (loading) return@LaunchedEffect
                            val keys = buildList {
                                if (showDex && !sorted) add(MdConstants.name)
                                addAll(failures)
                                listed.forEach { (lang, group) ->
                                    if (!sorted) add("language:$lang")
                                    addAll(group.map { it?.key ?: MdConstants.name })
                                }
                            }
                            val index = keys.indexOf(wanted)
                            if (index >= 0) state.scrollToItem(index)
                            delay(1600)
                            focus = null
                        }
                        LazyColumn(
                            state = state,
                            modifier = Modifier.fillMaxSize().sourceEdgeStretch(stretchTop = false),
                            overscrollEffect = null,
                            verticalArrangement = Arrangement.spacedBy(Size.small),
                        ) {
                            fun dexItem() {
                                item(key = MdConstants.name) {
                                    ExtensionCard(0, 1) {
                                        ListItem(
                                            colors = extensionRowColors(),
                                            modifier =
                                                Modifier.sourceFocus(focus == MdConstants.name)
                                                    .clickable(role = Role.Button) {
                                                        onClose()
                                                        openDex()
                                                    },
                                            headlineContent = { Text(MdConstants.name) },
                                            trailingContent = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement =
                                                        Arrangement.spacedBy(Size.small),
                                                ) {
                                                    HealthBadge(
                                                        health,
                                                        MdConstants.name,
                                                        check = {
                                                            scope.launch(Dispatchers.IO) {
                                                                monitor.check(dexProbe)
                                                            }
                                                        },
                                                    ) {
                                                        selected = MdConstants.name
                                                    }
                                                    Icon(
                                                        Icons.Outlined.Settings,
                                                        stringResource(
                                                            R.string.mi_configure,
                                                            MdConstants.name,
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            if (showDex && !sorted) dexItem()
                            if (
                                !loading &&
                                    targetKey != null &&
                                    targetKey != MdConstants.name &&
                                    rows.none { it.key == targetKey }
                            )
                                item {
                                    ExtensionNotice(
                                        stringResource(
                                            R.string.mi_source_failed,
                                            options.name(
                                                targetKey.substringAfterLast(':').toLongOrNull()
                                                    ?: -1,
                                            ) ?: targetKey.substringBefore(':'),
                                        ),
                                        error = true,
                                    ) {
                                        TextButton(onManage) {
                                            Text(stringResource(R.string.mi_extensions))
                                        }
                                    }
                                }
                            items(failures, key = { it }) { id ->
                                ExtensionNotice(
                                    stringResource(R.string.mi_source_failed, id),
                                    error = true,
                                ) {
                                    TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
                                }
                            }
                            if (!loading && rows.isEmpty() && failures.isEmpty())
                                item {
                                    EmptyScreen(
                                        UiText.StringResource(R.string.mi_no_trust),
                                        Modifier.fillParentMaxSize(),
                                        actions =
                                            listOf(
                                                Action(
                                                    UiText.StringResource(R.string.mi_extensions),
                                                    onManage,
                                                ),
                                            ),
                                    )
                                }
                            if (!loading && !showDex && rows.isNotEmpty() && groups.isEmpty())
                                item {
                                    EmptyScreen(
                                        UiText.StringResource(R.string.mi_empty),
                                        Modifier.fillParentMaxSize(),
                                    )
                                }
                            listed.forEach { (lang, group) ->
                                if (!sorted)
                                    item(key = "language:$lang") {
                                        Text(
                                            lang.uppercase(),
                                            Modifier.padding(
                                                horizontal = Size.medium,
                                                vertical = Size.small,
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                group.forEach { row ->
                                    if (row == null) dexItem()
                                    else
                                        item(key = row.key) {
                                            SourceCard(
                                                row,
                                                row.key !in disabled,
                                                row.key == focus,
                                                { checked ->
                                                    disabled =
                                                        if (checked) disabled - row.key
                                                        else disabled + row.key
                                                    options.disabled = disabled
                                                },
                                                { onOpen(row.key) },
                                                { removal = row.entry },
                                                {
                                                    HealthBadge(
                                                        health,
                                                        row.key,
                                                        row.name,
                                                        check =
                                                            if (row.key in disabled) null
                                                            else {
                                                                {
                                                                    scope.launch(Dispatchers.IO) {
                                                                        monitor.check(
                                                                            catalogProbe(
                                                                                row.key,
                                                                                row.source,
                                                                            ),
                                                                        )
                                                                    }
                                                                    Unit
                                                                }
                                                            },
                                                    ) {
                                                        selected = row.key
                                                    }
                                                },
                                            )
                                        }
                                }
                            }
                        }
                    }
                }
        }

        removal?.let { entry ->
            val affected = rows.removalTargets(entry)
            if (affected.isNotEmpty())
                AlertDialog(
                    onDismissRequest = { removal = null },
                    title = { Text(stringResource(R.string.mi_uninstall)) },
                    text = {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(Size.small),
                        ) {
                            Text(stringResource(R.string.mi_remove_package, entry.name, entry.id))
                            affected.forEach { Text("• ${it.name} · ${it.language.uppercase()}") }
                        }
                    },
                    dismissButton = {
                        TextButton({ removal = null }) { Text(stringResource(R.string.cancel)) }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = !loading,
                            onClick = {
                                removal = null
                                try {
                                    host.startActivity(
                                        Intent(
                                            Intent.ACTION_DELETE,
                                            Uri.fromParts("package", entry.id, null),
                                        ),
                                    )
                                } catch (_: RuntimeException) {
                                    host.toast(R.string.mi_delete_failed)
                                }
                            },
                        ) {
                            Text(
                                stringResource(R.string.mi_uninstall),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                )
        }
    }
}

@Composable
internal fun LanguageFilters(
    languages: List<String>,
    language: String?,
    select: (String?) -> Unit,
) {

    val multi = stringResource(R.string.mi_multi_language)
    fun name(code: String): String {
        if (code == "all" || code == "multi") return multi
        val locale = Locale.forLanguageTag(code)
        return "${locale.getDisplayName(locale)} · ${code.uppercase()}"
    }
    key(language) {
        SearchableFilterGroup(
            stringResource(R.string.language) +
                ": " +
                (language?.let(::name) ?: stringResource(R.string.mi_all_languages)),
            language != null,
        ) { query ->
            val matches =
                languages
                    .filter { code ->
                        val locale = Locale.forLanguageTag(code)
                        listOf(
                                name(code),
                                locale.displayName,
                                locale.getDisplayName(Locale.ENGLISH),
                            )
                            .any { it.contains(query, true) }
                    }
                    .sortedByDescending { it == language }
            FlowRow(
                Modifier.fillMaxWidth()
                    .heightIn(max = Size.huge * 4)
                    .verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Size.small),
            ) {
                FilterChipWrapper(
                    selected = language == null,
                    onClick = { select(null) },
                    name = stringResource(R.string.mi_all_languages),
                )
                matches.forEach { code ->
                    FilterChipWrapper(
                        selected = language == code,
                        onClick = { select(code) },
                        name = name(code),
                    )
                }
            }
        }
    }
}

@Composable
internal fun Modifier.sourceEdgeStretch(stretchTop: Boolean = true): Modifier {
    val scope = rememberCoroutineScope()
    val motion = scope.coroutineContext[MotionDurationScale]
    if (motion?.scaleFactor == 0f) return this
    var pull by remember { mutableFloatStateOf(0f) }
    val connection =
        remember(stretchTop) {
            object : NestedScrollConnection {
                private var release: Job? = null

                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    release?.cancel()
                    if (pull * available.y >= 0f) return Offset.Zero
                    val consumed = available.y.coerceIn(-maxOf(pull, 0f), -minOf(pull, 0f))
                    pull += consumed
                    return Offset(0f, consumed)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y == 0f)
                        return Offset.Zero
                    if (!stretchTop && available.y > 0f) return Offset.Zero
                    pull += available.y
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (pull == 0f) return Velocity.Zero
                    release?.cancel()
                    release = scope.launch {
                        animate(
                            pull,
                            0f,
                            animationSpec = spring(dampingRatio = 1f, stiffness = 450f),
                        ) { value, _ ->
                            pull = value
                        }
                    }
                    return Velocity(0f, available.y)
                }
            }
        }
    return clipToBounds().nestedScroll(connection).graphicsLayer {
        // Anchor the pulled edge and taper the stretch to 6% of the viewport.
        val distance = abs(pull)
        transformOrigin = TransformOrigin(0.5f, if (pull > 0f) 0f else 1f)
        scaleY = 1f + 0.06f * distance / (distance + size.height.coerceAtLeast(1f) * 0.25f)
    }
}

@Composable
private fun Modifier.sourceFocus(active: Boolean) =
    background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)

@Composable
private fun SourceCard(
    row: SourceRow,
    enabled: Boolean,
    focused: Boolean,
    toggle: (Boolean) -> Unit,
    open: () -> Unit,
    remove: () -> Unit,
    badge: @Composable () -> Unit,
) {
    val host = LocalContext.current
    ExtensionCard(0, 1) {
        Column {
            ListItem(
                colors = extensionRowColors(),
                modifier =
                    Modifier.sourceFocus(focused)
                        .clickable(enabled = enabled, role = Role.Button, onClick = open),
                leadingContent = {
                    val logo =
                        Modifier.size(Size.extraLarge + Size.medium)
                            .clip(MaterialTheme.shapes.medium)
                    if (row.icon != null) Image(row.icon.asImageBitmap(), null, logo)
                    else Icon(Icons.Outlined.Extension, null, logo)
                },
                headlineContent = { Text(row.name) },
                supportingContent = {
                    Text("${row.entry.version} · ${row.language.uppercase()}")
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Size.small),
                    ) {
                        badge()
                        Switch(checked = enabled, onCheckedChange = toggle)
                    }
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = Size.medium))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Size.medium, vertical = Size.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(open, Modifier.weight(1f, fill = false), enabled = enabled) {
                        Text(stringResource(R.string.mi_open_source))
                    }
                    if (row.source is ConfigurableSource || row.source is HttpSource)
                        ToolTipButton(
                            icon = Icons.Outlined.Settings,
                            toolTipLabel = stringResource(R.string.mi_configure, row.name),
                            onClick = {
                                SourceSettingsActivity.open(host, row.entry, row.source.id)
                            },
                        )
                }
                if (row.removable) {
                    ToolTipButton(
                        icon = Icons.Outlined.Delete,
                        toolTipLabel = stringResource(R.string.delete),
                        onClick = remove,
                    )
                }
            }
        }
    }
}
