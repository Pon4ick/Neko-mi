package org.nekomanga.presentation.screens.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import jp.wasabeef.gap.Gap
import org.nekomanga.R
import org.nekomanga.domain.manga.DisplayManga
import org.nekomanga.presentation.components.MangaGrid
import org.nekomanga.presentation.components.MangaList
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.functions.numberOfColumns
import org.nekomanga.presentation.screens.EmptyScreen
import org.nekomanga.presentation.theme.Size

@Composable
fun BrowseFilterPage(
    state: BrowseScreenState,
    retry: () -> Unit,
    displayMangaHolder: DisplayMangaHolder,
    isList: Boolean,
    isComfortableGrid: Boolean,
    outlineCovers: Boolean,
    dynamicCovers: Boolean,
    rawColumnCount: Float,
    pageLoading: Boolean,
    lastPage: Boolean,
    contentPadding: PaddingValues = PaddingValues(),
    onClick: (Long) -> Unit,
    onLongClick: (DisplayManga) -> Unit,
    loadNextPage: () -> Unit,
) {
    val empty = displayMangaHolder.filteredDisplayManga.isEmpty()
    val showOrder = state.localTitleOrder && (!lastPage || pageLoading)
    val hasHeader = state.unsupported.isNotEmpty() || showOrder || state.failed.isNotEmpty()
    val top = if (empty || hasHeader) contentPadding.calculateTopPadding() else Size.none
    val listPadding =
        if (hasHeader) PaddingValues(bottom = contentPadding.calculateBottomPadding())
        else contentPadding
    Column(
        Modifier.fillMaxSize().padding(top = top),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val unavailable = stringResource(R.string.mi_unavailable_source)
        fun labels(keys: Set<String>) = keys.joinToString { state.sourceNames[it] ?: unavailable }
        if (!empty && state.failed.isNotEmpty()) RetrySources(labels(state.failed), retry)
        if (state.unsupported.isNotEmpty())
            Text(
                stringResource(R.string.mi_unsupported_order, labels(state.unsupported)),
                Modifier.padding(horizontal = Size.small),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        if (showOrder)
            Text(
                stringResource(R.string.mi_loaded_order),
                Modifier.padding(horizontal = Size.small),
                style = MaterialTheme.typography.bodySmall,
            )
        if (empty) {
            Column(
                Modifier.fillMaxSize()
                    .padding(bottom = contentPadding.calculateBottomPadding())
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                EmptyScreen(
                    message = UiText.StringResource(resourceId = R.string.no_results_found),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.failed.isNotEmpty()) RetrySources(labels(state.failed), retry)
                if (!lastPage)
                    TextButton(onClick = loadNextPage) { Text(stringResource(R.string.mi_next)) }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                if (isList) {
                    MangaList(
                        mangaList = displayMangaHolder.filteredDisplayManga,
                        shouldOutlineCover = outlineCovers,
                        dynamicCover = dynamicCovers,
                        contentPadding = listPadding,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        lastPage = lastPage,
                        loadNextItems = loadNextPage,
                    )
                } else {
                    MangaGrid(
                        mangaList = displayMangaHolder.filteredDisplayManga,
                        shouldOutlineCover = outlineCovers,
                        dynamicCover = dynamicCovers,
                        contentPadding = listPadding,
                        columns = numberOfColumns(rawValue = rawColumnCount),
                        isComfortable = isComfortableGrid,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        lastPage = lastPage,
                        loadNextItems = loadNextPage,
                    )
                }
                if (pageLoading) {
                    val strokeWidth = with(LocalDensity.current) { Size.tiny.toPx() }
                    val stroke =
                        remember(strokeWidth) { Stroke(width = strokeWidth, cap = StrokeCap.Round) }
                    LinearWavyProgressIndicator(
                        modifier =
                            Modifier.fillMaxWidth()
                                .align(Alignment.TopStart)
                                .padding(top = listPadding.calculateTopPadding()),
                        color = MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.24f),
                        stroke = stroke,
                        trackStroke = stroke,
                    )
                }
            }
        }
    }
}

@Composable
private fun RetrySources(names: String, retry: () -> Unit) {
    ElevatedButton(
        onClick = retry,
        modifier = Modifier.padding(horizontal = Size.medium, vertical = Size.tiny),
    ) {
        Icon(Icons.Outlined.Refresh, contentDescription = null)
        Gap(Size.small)
        Text(
            stringResource(R.string.mi_retry_sources, names),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
