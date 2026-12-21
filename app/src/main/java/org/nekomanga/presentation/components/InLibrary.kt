package org.nekomanga.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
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
import org.nekomanga.presentation.theme.Size

@Composable
fun InLibraryIcon(offset: Dp, outline: Boolean) {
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
                modifier = Modifier.size(21.5.dp),
            )
        }
        Icon(
            imageVector = Icons.Default.Favorite,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(Size.mediumLarge),
        )
    }
}

@Composable
internal fun InLibraryBadge(outline: Boolean, offset: Dp = (-2).dp) {
    CoverLabel(outline, offset, stringResource(R.string.in_library))
}

internal data class BadgeStyle(
    val visible: Boolean = false,
    val language: Boolean = true,
    val hideDex: Boolean = false,
    val position: Alignment.Horizontal = Alignment.Start,
    val size: Int = 1,
)

internal val LocalBrowseBadges = staticCompositionLocalOf { BadgeStyle() }

@Composable
internal fun badgeStyle(enabled: Boolean, multiple: Boolean? = null): BadgeStyle {
    if (!enabled) return BadgeStyle()
    val options = remember { MiOptions() }
    val hideSingle by options.hideSingle.collectAsStateWithLifecycle()
    val language by options.language.collectAsStateWithLifecycle()
    val hideDex by options.hideDex.collectAsStateWithLifecycle()
    val position by options.position.collectAsStateWithLifecycle()
    val size by options.size.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val visible by
        produceState(!hideSingle || multiple == true, hideSingle, multiple, owner) {
            if (!hideSingle || multiple != null) value = !hideSingle || multiple == true
            else
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    value =
                        withContext(Dispatchers.IO) {
                            val disabled = SourceOptions(context).disabled
                            context.activeCatalogs(emptyList()).any { it.key !in disabled }
                        }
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
internal fun SourceBadge(manga: DisplayManga, outline: Boolean, offset: Dp = Size.none) {
    val style = LocalBrowseBadges.current
    if (!style.visible) return
    val id = manga.currentArtwork.extensionId
    val label = manga.sourceLabel ?: remember(id) { id?.let(ExtensionTitles::label) ?: DEX }
    if (style.hideDex && label == DEX) return
    CoverLabel(
        outline,
        offset,
        if (style.language) label else label.substringBeforeLast(" · "),
        style.size,
    )
}

private val CoverLabelShape = RoundedCornerShape(50, 25, 50, 25)

@Composable
private fun CoverLabel(outline: Boolean, offset: Dp, label: String, size: Int? = null) {
    val background = MaterialTheme.colorScheme.secondary
    val modifier = Modifier.offset(x = offset, y = offset)
    val surface =
        if (size == null) modifier.clip(CoverLabelShape).background(background)
        else modifier.background(background, CoverLabelShape)
    Box(
        surface.conditional(outline) { border(Outline.thickness, Outline.color, CoverLabelShape) },
    ) {
        val style =
            when (size) {
                0 -> MaterialTheme.typography.labelSmall
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.labelLarge
            }.copy(color = MaterialTheme.colorScheme.onSecondary)
        val padding = Modifier.padding(horizontal = Size.tiny, vertical = Size.extraTiny)
        if (size == null) {
            AutoSizeText(text = label, style = style, modifier = padding)
        } else {
            Text(
                text = label,
                style = style,
                modifier = padding,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                autoSize =
                    if (style.fontSize > 12.sp)
                        TextAutoSize.StepBased(12.sp, style.fontSize, 0.5.sp)
                    else null,
            )
        }
    }
}
