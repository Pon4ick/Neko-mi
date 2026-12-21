package org.nekomanga.presentation.screens.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.text.style.TextOverflow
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
    Column(Modifier.fillMaxSize()) {
        val unavailable = stringResource(R.string.mi_unavailable_source)
        fun labels(keys: Set<String>) = keys.joinToString { state.sourceNames[it] ?: unavailable }
        if (state.failed.isNotEmpty())
            TextButton(onClick = retry) {
                Text(
                    stringResource(R.string.mi_retry_sources, labels(state.failed)),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        if (state.unsupported.isNotEmpty())
            Text(
                stringResource(R.string.mi_unsupported_order, labels(state.unsupported)),
                Modifier.padding(horizontal = Size.small),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        if (state.localTitleOrder && (!lastPage || pageLoading))
            Text(
                stringResource(R.string.mi_loaded_order),
                Modifier.padding(horizontal = Size.small),
                style = MaterialTheme.typography.bodySmall,
            )
        if (displayMangaHolder.filteredDisplayManga.isEmpty()) {
            if (!lastPage)
                TextButton(onClick = loadNextPage) { Text(stringResource(R.string.mi_next)) }
            EmptyScreen(
                message = UiText.StringResource(resourceId = R.string.no_results_found),
                contentPadding = contentPadding,
            )
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                if (isList) {
                    MangaList(
                        mangaList = displayMangaHolder.filteredDisplayManga,
                        shouldOutlineCover = outlineCovers,
                        dynamicCover = dynamicCovers,
                        contentPadding = contentPadding,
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
                        contentPadding = contentPadding,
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
                            Modifier.fillMaxWidth().align(Alignment.TopStart).statusBarsPadding(),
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
