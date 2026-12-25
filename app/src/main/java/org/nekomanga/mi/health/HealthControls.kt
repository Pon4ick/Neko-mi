@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package org.nekomanga.mi.health

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.screens.settings.widgets.ListPreferenceWidget
import org.nekomanga.presentation.screens.settings.widgets.SwitchPreferenceWidget
import org.nekomanga.presentation.screens.settings.widgets.TextPreferenceWidget
import org.nekomanga.presentation.theme.Size

private val Status?.label
    get() =
        when (this) {
            null -> R.string.health_new
            Status.FAST -> R.string.mi_reachable
            Status.SLOW -> R.string.health_slow
            Status.VERY_SLOW -> R.string.health_very_slow
            Status.FORBIDDEN -> R.string.health_forbidden
            Status.LOGIN -> R.string.health_login
            Status.VERIFY -> R.string.health_verify
            Status.LIMITED -> R.string.health_limit
            Status.DNS -> R.string.health_dns
            Status.TIMEOUT -> R.string.health_timeout
            Status.NETWORK -> R.string.health_network
            Status.HTTP -> R.string.health_http
            Status.PARSE -> R.string.health_parse
            Status.UNSUPPORTED -> R.string.health_unsupported
            Status.UNMEASURED -> R.string.health_unmeasured
            Status.FAILED -> R.string.mi_unreachable
        }

private val Status?.failed
    get() =
        this != null &&
            !available &&
            !interaction &&
            this != Status.UNMEASURED &&
            this != Status.UNSUPPORTED &&
            this != Status.LIMITED

internal enum class HealthFilter(val title: Int) {
    ALL(R.string.health_any_status),
    AVAILABLE(R.string.mi_reachable),
    SLOW(R.string.health_slow),
    FAILED(R.string.mi_unreachable),
    ACTION(R.string.health_action),
    LIMIT(R.string.health_limit),
    NEW(R.string.health_new);

    fun matches(status: Status?) =
        when (this) {
            ALL -> true
            AVAILABLE -> status?.available == true
            SLOW -> status == Status.SLOW || status == Status.VERY_SLOW
            FAILED -> status.failed
            ACTION -> status?.interaction == true
            LIMIT -> status == Status.LIMITED
            NEW -> status == null
        }
}

internal enum class HealthOrder(val title: Int) {
    DEFAULT(R.string.health_default_order),
    FAST(R.string.health_fast_first),
    SLOW(R.string.health_slow_first),
    ISSUES(R.string.health_issues);

    fun rank(value: Reading?): Long =
        when (this) {
            DEFAULT -> 0
            ISSUES -> if (value == null) 2 else if (value.status.available) 1 else 0
            else ->
                if (value?.status?.available == true)
                    (value.ms ?: 0L) * (if (this == FAST) 1 else -1)
                else Long.MAX_VALUE
        }
}

@Composable
internal fun HealthBadge(
    state: HealthState,
    key: String,
    name: String = key,
    check: (() -> Unit)? = null,
    details: (() -> Unit)? = null,
) {
    val reading = state.readings[key]
    val running = key in state.running
    val description =
        stringResource(
            R.string.health_badge,
            name,
            stringResource(if (running) R.string.health_checking else reading?.status.label),
        )
    val view = stringResource(R.string.health_view)
    val target =
        if (details == null) Modifier
        else
            Modifier.clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel =
                        if (check == null) view else stringResource(R.string.health_check),
                    onClick = check ?: details,
                    onLongClickLabel = view,
                    onLongClick = details,
                )
                .semantics { contentDescription = description }
    Box(
        Modifier.sizeIn(minWidth = Size.huge, minHeight = Size.huge),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            running to reading,
            contentAlignment = Alignment.Center,
            label = "health",
        ) { (busy, result) ->
            if (busy) {
                val tint = MaterialTheme.colorScheme.primary
                Surface(
                    modifier = target,
                    shape = CircleShape,
                    color = tint.copy(alpha = .16f),
                    contentColor = tint,
                ) {
                    Box(Modifier.padding(horizontal = Size.smedium, vertical = Size.tiny)) {
                        LoadingIndicator(Modifier.size(Size.medium), color = tint)
                    }
                }
            } else {
                val colors = MaterialTheme.colorScheme
                val dark = colors.surface.luminance() < 0.5f
                val status = result?.status
                val (icon, tint) =
                    when (status) {
                        Status.FAST ->
                            Icons.Outlined.CheckCircle to
                                if (dark) Color(0xff83db9a) else Color(0xff126433)
                        Status.SLOW,
                        Status.LIMITED ->
                            Icons.Outlined.Schedule to
                                if (dark) Color(0xffffda63) else Color(0xff715600)
                        Status.VERY_SLOW -> Icons.Outlined.Schedule to colors.error
                        Status.FORBIDDEN -> Icons.Outlined.Shield to colors.error
                        Status.LOGIN -> Icons.Outlined.Lock to colors.primary
                        Status.VERIFY -> Icons.Outlined.Shield to colors.tertiary
                        null,
                        Status.UNSUPPORTED,
                        Status.UNMEASURED -> Icons.Outlined.HelpOutline to colors.onSurfaceVariant
                        else -> Icons.Outlined.ErrorOutline to colors.error
                    }
                Surface(
                    modifier = target,
                    shape = CircleShape,
                    color = tint.copy(alpha = .12f),
                    contentColor = tint,
                ) {
                    Row(
                        Modifier.padding(horizontal = Size.small, vertical = Size.tiny),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Size.tiny),
                    ) {
                        Icon(icon, stringResource(status.label), Modifier.size(Size.medium))
                        if (result?.http != null && result.http >= 400)
                            Text(
                                result.http.toString(),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        else if (status == Status.TIMEOUT)
                            Text(
                                stringResource(R.string.health_timeout_short),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        else if (status?.available == true && result.ms != null)
                            Text(
                                stringResource(R.string.health_ms, result.ms),
                                style = MaterialTheme.typography.labelMedium,
                            )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(type: ListCardType = ListCardType.Center, content: @Composable () -> Unit) {
    ExpressiveListCard(listCardType = type, content = content)
}

@Composable
private fun <T> Choice(
    title: Int,
    icon: ImageVector,
    value: T,
    entries: Map<T, String>,
    select: (T) -> Unit,
) {
    ListPreferenceWidget(
        value = value,
        title = stringResource(title),
        subtitle = entries[value],
        icon = icon,
        entries = entries,
        onValueChange = select,
    )
}

@Composable
internal fun HealthProgress(state: HealthState, monitor: HealthMonitor) {
    AnimatedVisibility(state.batch != null || state.offline) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Size.medium)) {
            if (state.offline) Text(stringResource(R.string.health_offline))
            state.batch?.let { progress ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.health_progress, progress.done, progress.total),
                        Modifier.weight(1f),
                    )
                    TextButton(monitor::cancel) { Text(stringResource(R.string.cancel)) }
                }
                LinearWavyProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun HealthControls(
    filter: HealthFilter,
    order: HealthOrder,
    changeFilter: (HealthFilter) -> Unit,
    changeOrder: (HealthOrder) -> Unit,
    monitor: HealthMonitor,
    state: HealthState,
) {
    var settings by rememberSaveable { mutableStateOf(false) }
    IconButton({ settings = true }) {
        Icon(Icons.Outlined.MoreVert, stringResource(R.string.health_settings))
    }
    if (settings)
        HealthSettings(monitor, state, { settings = false }) {
            SettingsRow(ListCardType.Top) {
                Choice(
                    R.string.health_filter,
                    Icons.Outlined.FilterList,
                    filter,
                    HealthFilter.entries.associateWith { stringResource(it.title) },
                    changeFilter,
                )
            }
            SettingsRow {
                Choice(
                    R.string.health_sort,
                    Icons.AutoMirrored.Outlined.Sort,
                    order,
                    HealthOrder.entries.associateWith { stringResource(it.title) },
                    changeOrder,
                )
            }
        }
}

@Composable
private fun HealthSettings(
    monitor: HealthMonitor,
    state: HealthState,
    close: () -> Unit,
    choices: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val options = remember { MiOptions() }
    var hours by remember { mutableIntStateOf(options.healthHours.get()) }
    var wifi by remember { mutableStateOf(options.healthWifi.get()) }
    var charging by remember { mutableStateOf(options.healthCharging.get()) }
    val intervals = HealthWorker.intervals
    fun interval(value: Int) {
        hours = value
        options.healthHours.set(value)
        HealthWorker.schedule(context)
    }
    ModalBottomSheet(
        onDismissRequest = close,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = Size.none,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(Size.medium),
            verticalArrangement = Arrangement.spacedBy(Size.tiny),
        ) {
            Text(
                stringResource(R.string.health_settings),
                modifier = Modifier.padding(bottom = Size.smedium),
                style = MaterialTheme.typography.titleLarge,
            )
            choices()
            val scheduled = hours in intervals
            SettingsRow {
                SwitchPreferenceWidget(
                    title = stringResource(R.string.health_auto),
                    icon = Icons.Outlined.Sync,
                    checked = scheduled,
                ) {
                    interval(if (it) 24 else 0)
                }
            }
            if (scheduled) {
                SettingsRow {
                    Choice(
                        R.string.health_interval,
                        Icons.Outlined.Schedule,
                        hours,
                        intervals.associateWith { stringResource(R.string.mi_hours, it) },
                        ::interval,
                    )
                }
                SettingsRow {
                    SwitchPreferenceWidget(
                        title = stringResource(R.string.mi_wifi),
                        icon = Icons.Outlined.Wifi,
                        checked = wifi,
                    ) {
                        wifi = it
                        options.healthWifi.set(it)
                        HealthWorker.schedule(context)
                    }
                }
                SettingsRow {
                    SwitchPreferenceWidget(
                        title = stringResource(R.string.health_charging),
                        icon = Icons.Outlined.BatteryChargingFull,
                        checked = charging,
                    ) {
                        charging = it
                        options.healthCharging.set(it)
                        HealthWorker.schedule(context)
                    }
                }
            }
            val canClear = state.batch == null && state.running.isEmpty()
            SettingsRow(ListCardType.Bottom) {
                TextPreferenceWidget(
                    icon = Icons.Outlined.Delete,
                    modifier = Modifier.alpha(if (canClear) 1f else .38f),
                    title = stringResource(R.string.health_clear),
                    onPreferenceClick =
                        if (!canClear) null
                        else {
                            {
                                monitor.clear()
                                close()
                            }
                        },
                )
            }
        }
    }
}

@Composable
internal fun Diagnostics(
    name: String,
    probe: Probe,
    source: HttpSource?,
    enabled: Boolean,
    state: HealthState,
    check: () -> Unit,
    close: () -> Unit,
) {
    val reading = state.readings[probe.key]
    val busy = probe.key in state.running
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val web =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            source?.let { scope.launch { ExtensionTitles.afterWebView(it.id) } }
        }
    var home by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source, enabled) {
        if (enabled && source != null)
            home =
                withContext(Dispatchers.IO) {
                    try {
                        source
                            .getHomeUrl()
                            .toHttpUrlOrNull()
                            ?.takeIf {
                                it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                            }
                            ?.toString()
                    } catch (_: RuntimeException) {
                        null
                    } catch (_: LinkageError) {
                        null
                    }
                }
    }
    val retry = reading?.retry ?: 0L
    var waiting by remember(retry) { mutableStateOf(retry > System.currentTimeMillis()) }
    LaunchedEffect(retry) {
        delay(retry - System.currentTimeMillis())
        waiting = false
    }
    fun date(time: Long) =
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))
    ModalBottomSheet(onDismissRequest = close) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Size.medium),
            verticalArrangement = Arrangement.spacedBy(Size.smedium),
        ) {
            Text(name, style = MaterialTheme.typography.titleLarge)
            HealthBadge(state, probe.key)
            Text(
                stringResource(if (busy) R.string.health_checking else reading?.status.label),
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.offline) Text(stringResource(R.string.health_offline))
            reading?.let {
                when (it.target) {
                    ProbeTarget.CATALOG -> Text(stringResource(R.string.health_catalog_target))
                    ProbeTarget.WEBSITE -> Text(stringResource(R.string.health_site_target))
                    null -> Unit
                }
                Text(stringResource(R.string.health_checked, date(it.checked)))
                if (it.success != null && it.ms != null)
                    Text(stringResource(R.string.health_success, date(it.success), it.ms))
                if (it.http != null) {
                    var details by rememberSaveable { mutableStateOf(false) }
                    TextButton({ details = !details }) {
                        Text(stringResource(R.string.health_details))
                    }
                    AnimatedVisibility(details) {
                        Text(stringResource(R.string.health_code, it.http))
                    }
                }
            }
            if (waiting) Text(stringResource(R.string.health_retry, date(retry)))
            if (!enabled) Text(stringResource(R.string.health_enable))
            if (enabled && source != null)
                home?.let { url ->
                    TextButton({
                        web.launch(WebViewActivity.extensionIntent(context, url, source))
                    }) {
                        Text(stringResource(R.string.open_in_webview))
                    }
                }
            Button(
                check,
                Modifier.fillMaxWidth(),
                enabled = enabled && !busy && !waiting && state.batch == null,
            ) {
                Text(
                    stringResource(
                        if (reading == null || reading.status.available) R.string.health_check
                        else R.string.retry,
                    ),
                )
            }
        }
    }
}
