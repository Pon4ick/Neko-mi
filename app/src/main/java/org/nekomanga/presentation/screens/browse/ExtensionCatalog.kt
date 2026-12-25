package org.nekomanga.presentation.screens.browse

import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.source.ResolvableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.system.toast
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.nekomanga.R
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.SignerChange
import org.nekomanga.data.extensions.sourceErrorRes
import org.nekomanga.logging.TimberKt
import org.nekomanga.mi.sources.CatalogTags
import org.nekomanga.presentation.components.FilterChipWrapper
import org.nekomanga.presentation.components.InLibraryBadge
import org.nekomanga.presentation.components.MangaCover
import org.nekomanga.presentation.components.MangaGridTitle
import org.nekomanga.presentation.components.SearchableFilterGroup
import org.nekomanga.presentation.components.ToolTipButton
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.screens.EmptyScreen
import org.nekomanga.presentation.theme.Shapes
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class RequestState<T : Any>(
    val value: T?,
    val error: Int,
    val message: String?,
    val loading: Boolean,
    val retry: () -> Unit,
)

@Composable
internal fun <T : Any> rememberRequest(revision: Int = 0, load: suspend () -> T): RequestState<T> {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<T?>(null) }
    var error by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(attempt, revision) {
        loading = true
        error = 0
        message = null
        try {
            result = withContext(Dispatchers.IO) { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            TimberKt.w { "Extension API: $e" }
            error = R.string.mi_failed_load
        } catch (e: Exception) {
            TimberKt.w {
                "Extension request: ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull()}"
            }
            error = e.sourceErrorRes()
            if (error == R.string.mi_source_error) message = (e as? IOException)?.message?.take(300)
        }
        loading = false
    }
    return RequestState(result, error, message, loading) {
        error = 0
        message = null
        attempt++
    }
}

@Composable
internal fun RequestStatus(state: RequestState<*>) {
    when {
        state.error != 0 ->
            ExtensionNotice(
                listOfNotNull(stringResource(state.error), state.message).joinToString("\n"),
                error = true,
            ) {
                TextButton(onClick = state.retry) {
                    Text(stringResource(R.string.retry))
                }
            }
        else -> ContainedLoadingIndicator()
    }
}

@Composable
internal fun ExtensionCatalog(initial: Source, sourceKey: String, close: () -> Unit) {
    val generation by ExtensionTitles.generation(initial.id).collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var filters by rememberSaveable { mutableStateOf(Bundle()) }
    var latest by rememberSaveable { mutableStateOf(false) }
    val browserScope = rememberCoroutineScope()
    val browser =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            browserScope.launch { ExtensionTitles.afterWebView(initial.id) }
        }
    val source =
        if (generation == 0L) initial
        else {
            val reload =
                key(sourceKey, generation) {
                    rememberRequest {
                        requireNotNull(ExtensionTitles.resolve(initial.id, sourceKey))
                    }
                }
            reload.value
                ?: run {
                    ExtensionWindow(initial.name, close) { RequestStatus(reload) }
                    return
                }
        }
    var showFilters by remember { mutableStateOf(false) }
    val capabilities =
        key(source) { rememberRequest { source.supportsLatest to source.getFilterList() } }
    val hasLatest = capabilities.value?.first == true
    val available = capabilities.value?.second

    val open = rememberOpenTitle()
    var catalogRevision by remember { mutableIntStateOf(0) }

    ExtensionWindow(
        "${source.name} · ${source.lang.uppercase()}",
        close,
        actions = {
            if (!available.isNullOrEmpty())
                ToolTipButton(
                    icon = Icons.Outlined.FilterList,
                    toolTipLabel = stringResource(R.string.mi_catalog_filters),
                    onClick = { showFilters = true },
                )
            ToolTipButton(
                icon = Icons.Outlined.Refresh,
                toolTipLabel = stringResource(R.string.refresh),
                onClick = { catalogRevision++ },
            )
            if (source is HttpSource)
                key(source) {
                    val scope = rememberCoroutineScope()
                    val context = LocalContext.current
                    var opening by remember { mutableStateOf(false) }
                    ToolTipButton(
                        icon = Icons.Default.Language,
                        toolTipLabel = stringResource(R.string.open_in_webview),
                        isEnabled = !opening,
                        onClick = {
                            opening = true

                            scope.launch {
                                try {
                                    val url =
                                        withContext(Dispatchers.IO) {
                                            val address = source.getHomeUrl()
                                            address.toHttpUrlOrNull()?.takeIf {
                                                it.isHttps &&
                                                    it.username.isEmpty() &&
                                                    it.password.isEmpty()
                                            }
                                        }
                                    if (url == null) context.toast(R.string.mi_source_error)
                                    else
                                        browser.launch(
                                            WebViewActivity.extensionIntent(
                                                context,
                                                url.toString(),
                                                source,
                                            ),
                                        )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: LinkageError) {
                                    context.toast(R.string.mi_failed_load)
                                } catch (e: Exception) {
                                    context.toast(e.sourceErrorRes())
                                } finally {
                                    opening = false
                                }
                            }
                        },
                    )
                }
        },
    ) {
        var firstPage by remember(source) { mutableStateOf(emptyList<SManga>()) }
        val focus = LocalFocusManager.current
        fun search() {
            focus.clearFocus()
            query = input.trim()
            page = 1
        }
        ExtensionSearch(
            input,
            {
                input = it
                if (it.isEmpty()) {
                    query = ""
                    page = 1
                }
            },
            submit = ::search,
        )
        if (query.isBlank() && filters.isEmpty && hasLatest) {
            ExtensionTabs(if (latest) 1 else 0, listOf(R.string.mi_popular, R.string.mi_latest)) {
                latest = it == 1
                page = 1
            }
        }
        if (capabilities.error != 0) RequestStatus(capabilities)
        if (showFilters && available != null) {
            CatalogFilters(available, filters, { showFilters = false }) {
                filters = it
                showFilters = false
                search()
            }
        }
        key(source, query, page, latest, filters) {
            val request =
                rememberRequest(catalogRevision) {
                    when {
                        query.isBlank() && filters.isEmpty && latest && source.supportsLatest ->
                            source.getLatestUpdates(page)
                        query.isBlank() && filters.isEmpty -> source.getPopularManga(page)
                        source is ResolvableSource &&
                            query.toHttpUrlOrNull() != null &&
                            source.isResolvable(query) -> {
                            when (val item = source.resolve(query)) {
                                is ResolvableSource.Resource.Manga ->
                                    MangasPage(listOf(item.manga), false)
                            }
                        }
                        else ->
                            source.getSearchManga(
                                page,
                                query,
                                source.getFilterList().also { it.applySelection(filters) },
                            )
                    }
                }
            if (request.loading || request.error != 0) RequestStatus(request)
            request.value?.let { catalog ->
                LaunchedEffect(catalog) {
                    if (query.isBlank() && page == 1 && filters.isEmpty && !latest)
                        firstPage = catalog.mangas
                }
                val results =
                    remember(catalog, firstPage) {
                        if (
                            query.isNotBlank() &&
                                filters.isEmpty &&
                                page == 1 &&
                                catalog.mangas.isEmpty() &&
                                !catalog.hasNextPage
                        )
                            firstPage.filter { it.title.contains(query, ignoreCase = true) }
                        else catalog.mangas
                    }
                val favorites by
                    remember(sourceKey) {
                            Injekt.get<AppDatabase>()
                                .mangaDao()
                                .observeFavoriteUrls(source.id)
                                .map { urls ->
                                    if (ExtensionTitles.key(source.id) == sourceKey) urls.toSet()
                                    else emptySet()
                                }
                        }
                        .collectAsStateWithLifecycle(emptySet())
                val scroll = rememberLazyGridState()

                val covers = remember(results) { results.any { !it.thumbnail_url.isNullOrBlank() } }
                if (results.isEmpty())
                    EmptyScreen(
                        UiText.StringResource(R.string.mi_empty),
                        Modifier.weight(1f).fillMaxWidth(),
                    )
                else
                    LazyVerticalGrid(
                        columns =
                            if (covers) GridCells.Adaptive(Size.squareCoverLarge + Size.large)
                            else GridCells.Fixed(1),
                        modifier = Modifier.weight(1f).padding(horizontal = Size.small),
                        state = scroll,
                        horizontalArrangement = Arrangement.spacedBy(Size.small),
                        verticalArrangement = Arrangement.spacedBy(Size.small),
                    ) {
                        items(results.distinctBy { it.url }, key = { it.url }) { entry ->
                            Column(
                                Modifier.clip(RoundedCornerShape(Shapes.coverRadius)).clickable {
                                    focus.clearFocus()
                                    open(Preview(source, entry, sourceKey))
                                },
                            ) {
                                if (covers) {
                                    Box {
                                        ExtensionCover(entry.thumbnail_url, Modifier.fillMaxWidth())
                                        if (entry.url in favorites) InLibraryBadge(false, Size.none)
                                    }
                                    MangaGridTitle(entry.title)
                                } else
                                    ListItem(
                                        headlineContent = { Text(entry.title) },
                                        trailingContent = {
                                            if (entry.url in favorites)
                                                InLibraryBadge(false, Size.none)
                                        },
                                    )
                            }
                        }
                    }
                if (page > 1 || catalog.hasNextPage)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { page-- }, enabled = page > 1) {
                            Text(stringResource(R.string.mi_previous))
                        }
                        Text(
                            stringResource(R.string.mi_page, page),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        TextButton(
                            onClick = { page++ },
                            enabled = catalog.hasNextPage,
                        ) {
                            Text(stringResource(R.string.mi_next))
                        }
                    }
            }
        }
    }
}

@Composable
private fun ExtensionCover(url: String?, modifier: Modifier) {
    Surface(
        modifier.aspectRatio(MangaCover.Book.ratio),
        shape = RoundedCornerShape(Shapes.coverRadius),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.MenuBook, null)
            val address =
                remember(url) {
                    url?.toHttpUrlOrNull()?.takeIf {
                        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                    }
                }
            if (address != null)
                AsyncImage(
                    model = address.toString(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
        }
    }
}

internal val previewIds = AtomicLong(-1)

internal val LocalOpenTitle =
    staticCompositionLocalOf<(Long) -> Unit> { error("Missing navigation") }

@Composable
internal fun rememberOpenTitle(): (Preview) -> Unit {
    val navigate = LocalOpenTitle.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<Preview, String>?>(null) }
    fun open(item: Preview, previous: String? = null) {
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    val id =
                        withContext(Dispatchers.IO) {
                            ExtensionTitles.open(item.source, item.manga, item.key, previous)
                        }
                    navigate(id)
                } catch (change: SignerChange) {
                    pending = item to change.previous
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    context.toast(e.sourceErrorRes())
                } catch (_: LinkageError) {
                    context.toast(R.string.mi_failed_load)
                } finally {
                    busy = false
                }
            }
        }
    }
    pending?.let { (item, previous) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.mi_replace_signer)) },
            text = {
                Text(
                    stringResource(
                        R.string.mi_replace_signer_detail,
                        item.source.name,
                        item.key.substringBefore(':'),
                        previous.split(':')[1],
                        item.key.split(':')[1],
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pending = null
                        open(item, previous)
                    },
                ) {
                    Text(stringResource(R.string.mi_replace_signer_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    return { open(it) }
}

@Composable
internal fun SourceControls(
    source: Source,
    values: Bundle?,
    blank: Boolean,
    change: (Bundle) -> Unit,
) {
    key(source) {
        val request = rememberRequest { source.supportsLatest to source.getFilterList() }
        if (request.loading || request.error != 0) RequestStatus(request)
        request.value?.let { (latest, fields) ->
            val selection = values ?: Bundle.EMPTY
            if (latest && blank)
                SearchableFilterGroup(
                    stringResource(R.string.sort),
                    selection.getBoolean("latest"),
                    searchable = false,
                ) {
                    Row {
                        listOf(R.string.mi_popular, R.string.mi_latest).forEachIndexed {
                            index,
                            label ->
                            FilterChipWrapper(
                                selected =
                                    selection.isEmpty && index == 0 ||
                                        selection.getBoolean("latest") && index == 1,
                                onClick = {
                                    change(
                                        Bundle().apply {
                                            if (index == 1) putBoolean("latest", true)
                                        },
                                    )
                                },
                                name = stringResource(label),
                            )
                        }
                    }
                }
            if (fields.isNotEmpty()) {
                FilterFields(
                    fields,
                    selection,
                    "",
                    "",
                    remember(fields) { CatalogTags(fields).names },
                ) { draft ->
                    change(Bundle(draft).apply { remove("latest") })
                }
            }
        }
    }
}
