package org.nekomanga.mi.alternatives

import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import java.text.NumberFormat
import java.util.Date
import jp.wasabeef.gap.Gap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.mi.health.Status
import org.nekomanga.presentation.components.MangaCover
import org.nekomanga.presentation.components.SoloBadge
import org.nekomanga.presentation.theme.Size

private val cardWidth = Size.squareCoverLarge + Size.large

@Composable
internal fun AlternativePlaceholder() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.width(cardWidth).padding(bottom = Size.smedium),
        verticalArrangement = Arrangement.spacedBy(Size.small),
    ) {
        Spacer(
            Modifier.fillMaxWidth()
                .padding(start = Size.extraTiny, top = Size.extraTiny)
                .aspectRatio(MangaCover.Book.ratio)
                .background(colors.surfaceContainerHighest, MaterialTheme.shapes.medium),
        )
        val line =
            Modifier.height(Size.smedium)
                .background(colors.surfaceVariant, MaterialTheme.shapes.small)
        Spacer(line.fillMaxWidth(.65f))
        Spacer(line.fillMaxWidth())
        Spacer(line.fillMaxWidth(.8f))
    }
}

@Composable
internal fun CompactAlternative(
    item: Alternative,
    dynamic: Boolean,
    modifier: Modifier,
    open: () -> Unit,
) {
    Column(
        modifier
            .width(cardWidth)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = stringResource(R.string.alt_open), onClick = open)
            .padding(bottom = Size.smedium),
        verticalArrangement = Arrangement.spacedBy(Size.tiny),
    ) {
        Box {
            MangaCover.Book(
                Modifier.fillMaxWidth().padding(start = Size.extraTiny, top = Size.extraTiny),
                artwork = item.artwork,
                dynamicCover = dynamic,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Size.tiny),
            ) {
                SoloBadge(
                    outline = true,
                    offset = Size.none,
                    backgroundColor = MaterialTheme.colorScheme.primary,
                    count = item.languageLabel(),
                    countColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Ahead(item.chapters?.ahead ?: 0)
            }
        }
        item.part?.let { part ->
            val label =
                if (part.number != null) stringResource(R.string.alt_part, part.number)
                else stringResource(part.relation.label)
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        SourceLine(item, compact = true)
        Text(
            item.title,
            maxLines = if (item.part != null) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
        )
        if (item.part == null) Confidence(item)
        else if (item.stale)
            Text(stringResource(R.string.alt_stale), style = MaterialTheme.typography.labelSmall)
        item.chapters?.let { ChapterDetails(it, compact = true) }
    }
}

@Composable
private fun Confidence(item: Alternative) {
    if (item.stale) {
        Text(
            stringResource(R.string.alt_stale),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        stringResource(
            if (item.confident) R.string.alt_confident else R.string.alt_possible,
            item.score,
        ),
        style = MaterialTheme.typography.labelSmall,
        color =
            if (item.confident) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Ahead(count: Int) {
    if (count > 0)
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.primary,
        ) {
            Text(
                stringResource(R.string.alt_ahead, count),
                Modifier.padding(horizontal = Size.tiny),
                style = MaterialTheme.typography.labelMedium,
            )
        }
}

@Composable
internal fun AlternativeSource.languageLabel() =
    languages
        .sorted()
        .joinToString { it.uppercase() }
        .ifBlank { stringResource(R.string.mi_multi_language) }

@Composable
private fun Alternative.languageLabel() =
    if (confirmedLanguages.isEmpty()) source.languageLabel()
    else confirmedLanguages.sorted().joinToString { it.uppercase() }

@Composable
private fun SourceLine(item: Alternative, compact: Boolean) {
    val source = item.source
    val context = LocalContext.current.applicationContext
    val pkg = source.packageName
    val logo by
        produceState<ImageBitmap?>(null, pkg) {
            value = pkg?.let {
                withContext(Dispatchers.IO) {
                    attempt {
                        context.packageManager
                            .getApplicationIcon(it)
                            .toBitmap(96, 96)
                            .asImageBitmap()
                    }
                }
            }
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val size = Modifier.size(if (compact) Size.medium else Size.large)
        val bitmap = logo
        if (bitmap == null)
            Icon(
                if (pkg == null) Icons.Outlined.Public else Icons.Outlined.Extension,
                null,
                size,
            )
        else Image(bitmap, null, size)
        Gap(Size.tiny)
        Text(
            if (compact) source.name
            else stringResource(R.string.alt_source, source.name, item.languageLabel()),
            style = MaterialTheme.typography.labelMedium,
            maxLines = if (compact) 1 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ChapterDetails(summary: ChapterSummary, compact: Boolean = false) {
    val style = MaterialTheme.typography.bodySmall
    Text(stringResource(R.string.alt_chapters, summary.count), style = style)
    if (!compact)
        summary.latest?.let {
            Text(
                stringResource(R.string.alt_latest, NumberFormat.getNumberInstance().format(it)),
                style = style,
            )
        }
    summary.updatedAt?.let {
        Text(
            DateFormat.getDateFormat(LocalContext.current).format(Date(it)),
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun AlternativeRow(
    item: Alternative,
    dynamic: Boolean,
    inLibrary: Boolean,
    compare: () -> Unit,
    open: () -> Unit,
    migrate: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(Size.smedium)) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(onClickLabel = stringResource(R.string.alt_open), onClick = open),
                horizontalArrangement = Arrangement.spacedBy(Size.smedium),
            ) {
                Column(
                    Modifier.width(Size.squareCoverMedium),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MangaCover.Book(
                        Modifier.fillMaxWidth(),
                        artwork = item.artwork,
                        dynamicCover = dynamic,
                    )
                    Gap(Size.tiny)
                    Ahead(item.chapters?.ahead ?: 0)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Size.tiny)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    SourceLine(item, compact = false)
                    Confidence(item)
                    item.chapters?.let { ChapterDetails(it) }
                    item.health?.let { reading ->
                        val status =
                            stringResource(
                                when {
                                    reading.status.available -> R.string.mi_reachable
                                    reading.status == Status.LOGIN -> R.string.health_login
                                    reading.status == Status.VERIFY -> R.string.health_verify
                                    reading.status == Status.UNMEASURED ->
                                        R.string.health_unmeasured
                                    else -> R.string.mi_unreachable
                                },
                            )
                        Text(
                            reading.ms?.let { stringResource(R.string.alt_latency, status, it) }
                                ?: status,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (item.comparisonFailed)
                        Text(
                            stringResource(R.string.alt_compare_failed),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Size.small),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.comparing) ContainedLoadingIndicator()
                else
                    TextButton(onClick = compare) {
                        Text(
                            stringResource(
                                when {
                                    item.comparisonFailed -> R.string.retry
                                    item.chapters == null -> R.string.alt_compare
                                    else -> R.string.alt_update
                                },
                            ),
                        )
                    }
                if (inLibrary)
                    FilledTonalButton(onClick = migrate) {
                        Text(stringResource(R.string.mi_migrate))
                    }
            }
        }
    }
}
