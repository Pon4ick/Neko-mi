package org.nekomanga.presentation.screens.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.nekomanga.R
import org.nekomanga.presentation.components.bars.TitleTopAppBar
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.components.scaffold.ChildScreenScaffold
import org.nekomanga.presentation.functions.getTopAppBarColor
import org.nekomanga.presentation.theme.Size

@Composable
internal fun ExtensionWindow(
    title: String,
    back: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = back,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val behavior = TopAppBarDefaults.pinnedScrollBehavior()
        ChildScreenScaffold(
            scrollBehavior = behavior,
            topBar = {
                TitleTopAppBar(
                    color = getTopAppBarColor(true, false).first,
                    title = title,
                    navigationIcon = Icons.AutoMirrored.Outlined.ArrowBack,
                    navigationIconLabel = stringResource(R.string.back),
                    onNavigationIconClicked = back,
                    incognitoMode = false,
                    scrollBehavior = behavior,
                    actions = actions,
                )
            },
        ) { padding ->
            Column(
                Modifier.fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .padding(horizontal = Size.small),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun ExtensionTabs(selected: Int, labels: List<Int>, select: (Int) -> Unit) {
    SecondaryScrollableTabRow(selectedTabIndex = selected, edgePadding = Size.none) {
        labels.forEachIndexed { index, label ->
            Tab(
                selected == index,
                onClick = { select(index) },
                text = { Text(stringResource(label)) },
            )
        }
    }
}

internal fun <T> LazyListScope.extensionRows(
    rows: List<T>,
    key: ((T) -> Any)? = null,
    content: @Composable (T) -> Unit,
) {
    itemsIndexed(rows, key = key?.let { id -> { _, row -> id(row) } }) { index, row ->
        ExtensionCard(index, rows.size) { content(row) }
    }
}

@Composable
internal fun ExtensionCard(index: Int, count: Int, content: @Composable () -> Unit) {
    ExpressiveListCard(
        modifier = Modifier.padding(horizontal = Size.small),
        listCardType =
            when {
                count == 1 -> ListCardType.Single
                index == 0 -> ListCardType.Top
                index == count - 1 -> ListCardType.Bottom
                else -> ListCardType.Center
            },
        content = content,
    )
}

@Composable
internal fun extensionRowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
internal fun ExtensionSearch(
    value: String,
    change: (String) -> Unit,
    hint: Int = R.string.search,
    submit: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    TextField(
        value,
        change,
        Modifier.fillMaxWidth().padding(Size.small),
        singleLine = true,
        shape = CircleShape,
        colors =
            TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        placeholder = {
            Text(stringResource(hint), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = {
            if (submit == null) Icon(Icons.Outlined.Search, null)
            else
                IconButton(onClick = submit) {
                    Icon(Icons.Outlined.Search, stringResource(R.string.search))
                }
        },
        trailingIcon = {
            if (value.isNotEmpty())
                IconButton(onClick = { change("") }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.mi_clear))
                }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions =
            KeyboardActions(
                onSearch = {
                    focus.clearFocus()
                    submit?.invoke()
                },
            ),
    )
}

@Composable
internal fun ExtensionNotice(
    message: String,
    error: Boolean = false,
    action: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(Size.small),
        shape = MaterialTheme.shapes.large,
        color = if (error) colors.errorContainer else colors.surfaceContainer,
    ) {
        Column(
            Modifier.padding(Size.medium),
            verticalArrangement = Arrangement.spacedBy(Size.small),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            action()
        }
    }
}
