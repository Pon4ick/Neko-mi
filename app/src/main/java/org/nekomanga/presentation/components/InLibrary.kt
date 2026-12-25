package org.nekomanga.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.domain.manga.DisplayManga
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle
import org.nekomanga.presentation.extensions.conditional
import org.nekomanga.presentation.screens.browse.DEX
import org.nekomanga.presentation.screens.browse.activeCatalogs
import org.nekomanga.presentation.theme.Shapes
import org.nekomanga.presentation.theme.Size

@Composable
fun InLibraryIcon(offset: Dp, outline: Boolean) {
    val iconSize =
        when (LocalBrowseBadges.current.size) {
            0 -> Size.medium
            2 -> Size.large
            else -> Size.mediumLarge
        }
    val inLibraryDescription = stringResource(id = R.string.in_library)
    Box(
        modifier =
            Modifier.offset(x = offset, y = offset).semantics {
                contentDescription = inLibraryDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        if (outline) {
            Icon(
                imageVector = Icons.Outlined.Favorite,
                contentDescription = null,
                tint = Outline.color,
                modifier = Modifier.size(iconSize + Outline.thickness * 2),
            )
        }
        Icon(
            imageVector = Icons.Default.Favorite,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun InLibraryBadge(outline: Boolean, offset: Dp = (-2).dp) {
    val shape = RoundedCornerShape(50, 25, 50, 25)
    Box(
        Modifier.offset(offset, offset)
            .clip(shape)
            .background(MaterialTheme.colorScheme.secondary)
            .conditional(outline) { border(Outline.thickness, Outline.color, shape) },
    ) {
        AutoSizeText(
            text = stringResource(R.string.in_library),
            style =
                LocalBrowseBadges.current
                    .textStyle()
                    .copy(color = MaterialTheme.colorScheme.onSecondary),
            minFontSize = 11.sp,
            modifier = Modifier.padding(horizontal = Size.tiny, vertical = Size.extraTiny),
        )
    }
}

internal data class BadgeStyle(
    val visible: Boolean = false,
    val language: Boolean = true,
    val hideDex: Boolean = false,
    val position: Alignment.Horizontal = Alignment.Start,
    val size: Int = 1,
)

@Composable
internal fun BadgeStyle.textStyle(counter: Boolean = false) =
    when (size) {
        0 -> MaterialTheme.typography.labelSmall
        2 ->
            if (counter) MaterialTheme.typography.labelLarge
            else MaterialTheme.typography.titleMedium
        else ->
            if (counter) MaterialTheme.typography.labelMedium
            else MaterialTheme.typography.labelLarge
    }

internal val LocalBrowseBadges = staticCompositionLocalOf { BadgeStyle() }

@Composable
internal fun badgeStyle(enabled: Boolean, multiple: Boolean? = null): BadgeStyle {
    val options = remember { MiOptions() }
    val size by options.size.collectAsStateWithLifecycle()
    if (!enabled) return BadgeStyle(size = size)
    val hideSingle by options.hideSingle.collectAsStateWithLifecycle()
    val language by options.language.collectAsStateWithLifecycle()
    val hideDex by options.hideDex.collectAsStateWithLifecycle()
    val position by options.position.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val visible =
        when {
            !hideSingle -> true
            multiple != null -> multiple
            else -> {
                val sources = remember(context) { SourceOptions(context) }
                val cached = remember(sources) { sources.hasEnabledCatalog() }
                val available by
                    produceState(cached, sources, owner) {
                        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            value =
                                withContext(Dispatchers.IO) {
                                    context.activeCatalogs(emptyList())
                                    sources.hasEnabledCatalog()
                                }
                        }
                    }
                available
            }
        }
    return BadgeStyle(
        visible,
        language,
        hideDex,
        when (position) {
            1 -> Alignment.CenterHorizontally
            2 -> Alignment.End
            else -> Alignment.Start
        },
        size,
    )
}

@Composable
internal fun ColumnScope.SourceBadge(
    manga: DisplayManga,
    outline: Boolean,
    onCover: Boolean = false,
) {
    val style = LocalBrowseBadges.current
    if (!style.visible) return
    val id = manga.currentArtwork.extensionId
    val label = manga.sourceLabel ?: remember(id) { id?.let(ExtensionTitles::label) ?: DEX }
    if (style.hideDex && label == DEX) return
    val shape =
        when {
            !onCover -> RoundedCornerShape(50, 25, 50, 25)
            style.position == Alignment.Start ->
                RoundedCornerShape(Size.tiny, Shapes.coverRadius, Size.tiny, Shapes.coverRadius)
            style.position == Alignment.End ->
                RoundedCornerShape(Shapes.coverRadius, Size.tiny, Shapes.coverRadius, Size.tiny)
            else -> RoundedCornerShape(Size.small)
        }
    val textStyle = style.textStyle()
    Text(
        text = if (style.language) label else label.substringBeforeLast(" · "),
        style = textStyle,
        color = MaterialTheme.colorScheme.onSecondary,
        modifier =
            Modifier.align(if (onCover) style.position else Alignment.Start)
                .conditional(onCover) {
                    val x =
                        when (style.position) {
                            Alignment.Start -> -Size.extraTiny
                            Alignment.End -> Size.extraTiny
                            else -> Size.none
                        }
                    offset(x = x, y = Size.extraTiny)
                }
                .background(MaterialTheme.colorScheme.secondary, shape)
                .conditional(outline) { border(Outline.thickness, Outline.color, shape) }
                .padding(
                    horizontal = if (onCover) Size.small else Size.tiny,
                    vertical = Size.extraTiny,
                ),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize =
            if (textStyle.fontSize > 11.sp)
                TextAutoSize.StepBased(11.sp, textStyle.fontSize, 0.5.sp)
            else null,
    )
}
