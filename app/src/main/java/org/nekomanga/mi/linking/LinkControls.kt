package org.nekomanga.mi.linking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.util.manga.toDisplayManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.nekomanga.R
import org.nekomanga.mi.backup.BackupSources
import org.nekomanga.presentation.components.MangaCover
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.components.sheets.AddMergedSourceItem
import org.nekomanga.presentation.components.theme.ThemeColorState
import org.nekomanga.presentation.components.theme.defaultThemeColorState
import org.nekomanga.presentation.theme.Size

@Composable
internal fun TitleRow(
    title: Manga,
    index: Int = 0,
    count: Int = 1,
    theme: ThemeColorState = defaultThemeColorState(),
    onClick: (() -> Unit)? = null,
    remove: (() -> Unit)? = null,
) {
    val display = title.toDisplayManga()
    val type =
        when {
            count == 1 -> ListCardType.Single
            index == 0 -> ListCardType.Top
            index == count - 1 -> ListCardType.Bottom
            else -> ListCardType.Center
        }
    ExpressiveListCard(listCardType = type, themeColorState = theme) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(Size.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Size.smedium),
        ) {
            MangaCover.Square.invoke(
                artwork = display.currentArtwork,
                shouldOutlineCover = true,
                dynamicCover = false,
                modifier = Modifier.size(Size.extraHuge),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    display.getTitle(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    title.sourceName(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (remove != null)
                IconButton(onClick = remove) {
                    Icon(
                        Icons.Default.Cancel,
                        stringResource(R.string.mi_link_remove) + ": " + display.getTitle(),
                        tint = theme.primaryColor,
                        modifier = Modifier.size(Size.largePlus),
                    )
                }
        }
    }
}

@Composable
internal fun LinkControls(
    id: Long,
    store: TitleLinkStore,
    linked: LinkedTitles?,
    theme: ThemeColorState,
    open: (Long) -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val before = remember { linked?.group }
    val initial = remember { before ?: TitleGroup(listOf(id)) }
    var ids by rememberSaveable { mutableStateOf(initial.members) }
    var primary by rememberSaveable { mutableLongStateOf(initial.primary) }
    var cover by rememberSaveable { mutableLongStateOf(initial.cover) }
    var metadata by rememberSaveable { mutableLongStateOf(initial.metadata) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val draft = TitleGroup(ids, primary, cover, metadata, initial.key)
    val observed by
        key(ids) {
            remember(ids) {
                    combine(ids.map { store.manga.observeMangaById(it) }) { it.filterNotNull() }
                }
                .collectAsStateWithLifecycle(initialValue = null)
        }
    val titles = observed.orEmpty()
    val ready = titles.map { it.id } == ids
    fun remove(member: Long) {
        val next = draft.remove(member) ?: TitleGroup(ids - member)
        ids = next.members
        primary = next.primary
        cover = next.cover
        metadata = next.metadata
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        CompositionLocalProvider(LocalRippleConfiguration provides theme.rippleConfiguration) {
            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth(),
                contentPadding = PaddingValues(Size.medium),
                verticalArrangement = Arrangement.spacedBy(Size.tiny),
            ) {
                if (observed == null)
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ContainedLoadingIndicator()
                        }
                    }
                itemsIndexed(titles, key = { _, title -> title.id!! }) { index, title ->
                    val member = title.id!!
                    TitleRow(
                        title,
                        index,
                        titles.size,
                        theme,
                        onClick =
                            if (member == id || saving) null
                            else
                                ({
                                    close()
                                    open(member)
                                }),
                        remove =
                            if (!saving && ids.size > 1 && (before != null || member != id))
                                ({ remove(member) })
                            else null,
                    )
                }
                if (ready && !saving)
                    item {
                        Box(Modifier.padding(vertical = Size.small)) {
                            AddMergedSourceItem(theme, stringResource(R.string.mi_link_select)) {
                                picking = true
                            }
                        }
                    }
                if (ids.size > 1 && ready) {
                    item {
                        Role(
                            theme,
                            ListCardType.Top,
                            Icons.Default.Star,
                            R.string.mi_link_primary,
                            titles,
                            primary,
                        ) {
                            primary = it
                        }
                    }
                    item {
                        Role(
                            theme,
                            ListCardType.Center,
                            Icons.Default.Image,
                            R.string.mi_link_art,
                            titles,
                            cover,
                        ) {
                            cover = it
                        }
                    }
                    item {
                        Role(
                            theme,
                            ListCardType.Bottom,
                            Icons.Default.Info,
                            R.string.mi_link_metadata,
                            titles,
                            metadata,
                        ) {
                            metadata = it
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.mi_link_hint),
                        Modifier.padding(Size.small),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (error || (observed != null && !ready))
                Text(
                    stringResource(R.string.mi_link_conflict),
                    Modifier.padding(horizontal = Size.medium),
                    color = MaterialTheme.colorScheme.error,
                )
            Button(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(horizontal = Size.medium)
                        .padding(bottom = Size.mediumLarge)
                        .heightIn(min = Size.huge),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = theme.containerColor,
                        contentColor = theme.onContainerColor,
                    ),
                enabled = ready && !saving && draft != initial,
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            store.links.applySelection(before, draft)
                            close()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) {
                if (saving) ContainedLoadingIndicator()
                else
                    Text(
                        stringResource(
                            if (ids.size < initial.members.size && initial.members.containsAll(ids))
                                R.string.mi_link_split
                            else R.string.mi_link_merge,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
            }
        }
        if (picking && ready)
            TitlePicker(store, titles, before?.key, { picking = false }) { selected ->
                ids = ids + selected
                picking = false
            }
    }
}

internal fun Manga.identity() = BackupSources.identity(source, url)

@Composable
private fun Role(
    theme: ThemeColorState,
    type: ListCardType,
    icon: ImageVector,
    label: Int,
    titles: List<Manga>,
    selected: Long,
    change: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ExpressiveListCard(listCardType = type, themeColorState = theme) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable { expanded = true }
                    .padding(horizontal = Size.medium, vertical = Size.smedium),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Size.smedium),
            ) {
                Icon(icon, null, tint = theme.primaryColor)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                    Text(
                        titles.first { it.id == selected }.caption(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Default.ArrowDropDown, null)
            }
        }
        DropdownMenu(expanded, { expanded = false }) {
            titles.forEach { title ->
                DropdownMenuItem(
                    text = { Text(title.caption()) },
                    leadingIcon = {
                        RadioButton(
                            selected == title.id,
                            null,
                            colors = RadioButtonDefaults.colors(selectedColor = theme.primaryColor),
                        )
                    },
                    onClick = {
                        change(title.id!!)
                        expanded = false
                    },
                )
            }
        }
    }
}
