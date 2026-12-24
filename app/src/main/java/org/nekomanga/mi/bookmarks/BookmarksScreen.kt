package org.nekomanga.mi.bookmarks

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.nekomanga.R
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.presentation.components.ToolTipButton
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.components.bars.TitleTopAppBar
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.components.scaffold.ChildScreenScaffold
import org.nekomanga.presentation.screens.Action
import org.nekomanga.presentation.screens.EmptyScreen
import org.nekomanga.presentation.screens.LoadingScreen
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal enum class BookmarkOrder(val label: Int) {
    Newest(R.string.newest),
    Oldest(R.string.oldest),
    Title(R.string.title),
}

internal fun List<BookmarkRow>.selectBookmarks(
    query: String,
    notes: Boolean,
    order: BookmarkOrder,
): List<BookmarkRow> {
    val term = query.trim()
    val selected = filter { row ->
        (!notes || row.note.isNotBlank()) &&
            (row.title.contains(term, true) ||
                row.note.contains(term, true) ||
                row.chapterName.orEmpty().contains(term, true) ||
                row.number?.toString()?.contains(term) == true ||
                (row.page + 1).toString() == term)
    }
    return when (order) {
        BookmarkOrder.Newest -> selected
        BookmarkOrder.Oldest -> selected.asReversed()
        BookmarkOrder.Title ->
            selected.sortedWith(compareBy({ it.title.lowercase() }, { it.number }, { it.page }))
    }
}

@Composable
internal fun BookmarksScreen(
    owner: Long?,
    onBookmarkOpened: () -> Unit = {},
    back: (() -> Unit)? = null,
) {
    val dao = remember { Injekt.get<AppDatabase>().bookmarks() }
    var retry by remember { mutableIntStateOf(0) }
    val result by
        remember(owner, retry) {
                dao.observe(owner).map { Result.success(it) }.catch { emit(Result.failure(it)) }
            }
            .collectAsStateWithLifecycle(initialValue = null)
    var query by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf(false) }
    var order by rememberSaveable { mutableStateOf(BookmarkOrder.Newest) }
    var menu by remember { mutableStateOf(false) }
    val all = result?.getOrNull()
    val rows =
        remember(all, query, notes, order) { all.orEmpty().selectBookmarks(query, notes, order) }
    val sortMenu: @Composable () -> Unit = {
        Box {
            ToolTipButton(
                toolTipLabel = stringResource(R.string.sort),
                icon = Icons.AutoMirrored.Outlined.Sort,
                onClick = { menu = true },
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                BookmarkOrder.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.label)) },
                        leadingIcon = {
                            RadioButton(selected = order == option, onClick = null)
                        },
                        onClick = {
                            order = option
                            menu = false
                        },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mi_page_notes)) },
                    leadingIcon = { Checkbox(checked = notes, onCheckedChange = null) },
                    onClick = {
                        notes = !notes
                        menu = false
                    },
                )
            }
        }
    }
    BookmarkLayout(
        subtitle = if (owner != null) all?.firstOrNull()?.title.orEmpty() else "",
        back = back,
        actions = sortMenu,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = Size.medium)) {
            if (!all.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = MaterialTheme.shapes.extraLarge,
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        placeholder = { Text(stringResource(R.string.search)) },
                        trailingIcon = {
                            if (query.isNotEmpty())
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Outlined.Close, stringResource(R.string.clear))
                                }
                        },
                    )
                    if (back == null) sortMenu()
                }
                if (notes)
                    InputChip(
                        selected = true,
                        onClick = { notes = false },
                        label = { Text(stringResource(R.string.mi_page_notes)) },
                        trailingIcon = { Icon(Icons.Outlined.Close, null) },
                    )
            }
            when {
                result == null -> LoadingScreen()
                all == null ->
                    EmptyScreen(
                        UiText.StringResource(R.string.mi_page_error),
                        actions = listOf(Action(UiText.StringResource(R.string.retry)) { retry++ }),
                    )
                all.isEmpty() -> EmptyScreen(UiText.StringResource(R.string.mi_page_empty))
                rows.isEmpty() ->
                    EmptyScreen(
                        UiText.StringResource(R.string.mi_page_no_match),
                        actions =
                            listOf(
                                Action(UiText.StringResource(R.string.clear)) {
                                    query = ""
                                    notes = false
                                },
                            ),
                    )
                else ->
                    LazyColumn(
                        contentPadding = PaddingValues(vertical = Size.small),
                        verticalArrangement = Arrangement.spacedBy(Size.tiny),
                    ) {
                        itemsIndexed(
                            rows,
                            key = { _, row -> "${row.owner}:${row.page}:${row.chapterUrl}" },
                        ) { index, row ->
                            val type =
                                when {
                                    rows.size == 1 -> ListCardType.Single
                                    index == 0 -> ListCardType.Top
                                    index == rows.lastIndex -> ListCardType.Bottom
                                    else -> ListCardType.Center
                                }
                            ExpressiveListCard(
                                modifier = Modifier.animateItem(),
                                listCardType = type,
                            ) {
                                BookmarkItem(dao, row, onBookmarkOpened)
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun BookmarkLayout(
    subtitle: String,
    back: (() -> Unit)?,
    actions: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (back == null) {
        content(PaddingValues(top = Size.small))
        return
    }
    val title = stringResource(R.string.mi_pages)
    val backLabel = stringResource(R.string.back)
    val behavior = TopAppBarDefaults.pinnedScrollBehavior()
    ChildScreenScaffold(
        scrollBehavior = behavior,
        topBar = {
            TitleTopAppBar(
                color = MaterialTheme.colorScheme.surface,
                title = title,
                subtitle = subtitle,
                navigationIconLabel = backLabel,
                navigationIcon = Icons.AutoMirrored.Outlined.ArrowBack,
                incognitoMode = false,
                onNavigationIconClicked = back,
                scrollBehavior = behavior,
                actions = { actions() },
            )
        },
    ) { padding ->
        content(padding)
    }
}

@Composable
private fun BookmarkItem(dao: BookmarkDao, row: BookmarkRow, onBookmarkOpened: () -> Unit) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf(false) }
    val preview by
        produceState<ByteArray?>(null, row.created) {
            value =
                try {
                    dao.preview(row.owner, row.chapterUrl, row.page)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
        }
    val missing = stringResource(R.string.mi_page_missing)
    val chapter =
        row.number
            ?.takeIf { it >= 0 }
            ?.let { stringResource(R.string.chapter_, it.toString().removeSuffix(".0")) }
            ?: row.chapterName
            ?: missing
    Row(
        Modifier.fillMaxWidth()
            .clickable {
                val id = row.chapterId
                if (id == null) Toast.makeText(context, missing, Toast.LENGTH_SHORT).show()
                else {
                    context.startActivity(
                        ReaderActivity.newIntent(context, row.owner, id, bookmarkPage = row.page),
                    )
                    onBookmarkOpened()
                }
            }
            .padding(Size.smedium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Size.small),
    ) {
        Box(
            Modifier.size(Size.squareCoverMedium, Size.squareCoverLarge)
                .clip(RoundedCornerShape(Size.smedium)),
            contentAlignment = Alignment.Center,
        ) {
            if (preview == null)
                Icon(
                    Icons.Outlined.ImageNotSupported,
                    stringResource(R.string.mi_page_preview_missing),
                )
            else
                AsyncImage(
                    model = preview,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
        }
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium)
            Text(
                "$chapter · ${stringResource(R.string.page_,row.page+1)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (row.note.isNotBlank()) Text(row.note, style = MaterialTheme.typography.bodyMedium)
            Text(
                remember(row.created) { DateFormat.getDateInstance().format(Date(row.created)) },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ToolTipButton(
            toolTipLabel = stringResource(R.string.mi_page_edit),
            icon = Icons.Outlined.Edit,
            onClick = { editing = true },
        )
    }
    if (editing)
        BookmarkEditor(dao, row.owner, row.chapterUrl, row.page, row.note) { editing = false }
}
