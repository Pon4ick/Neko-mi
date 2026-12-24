package org.nekomanga.presentation.screens.browse

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import org.nekomanga.R
import org.nekomanga.presentation.components.AppBar
import org.nekomanga.presentation.components.AppBarActions
import org.nekomanga.presentation.components.AutoSizeText
import org.nekomanga.presentation.components.FlexibleTopBar
import org.nekomanga.presentation.components.FlexibleTopBarColors
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.components.icons.IncognitoIcon
import org.nekomanga.presentation.functions.getTopAppBarColor
import org.nekomanga.presentation.theme.Size

@Composable
fun BrowseScreenTopBar(
    browseScreenState: BrowseScreenState,
    scrollBehavior: TopAppBarScrollBehavior,
    mainDropDown: AppBar.MainDropdown,
    openSheetClick: () -> Unit,
    refreshSources: (String?) -> Unit,
) {

    var extensionsOpen by rememberSaveable { mutableStateOf(false) }
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    if (sourcesOpen)
        ExtensionSourcesSheet(
            onClose = {
                sourcesOpen = false
                refreshSources(null)
            },
            onOpen = {
                sourcesOpen = false
                refreshSources(it)
            },
            managingExtensions = extensionsOpen,
            onManage = { extensionsOpen = true },
        )
    if (extensionsOpen)
        ExtensionSheet(
            openCatalog = { key ->
                extensionsOpen = false
                sourcesOpen = false
                refreshSources(key)
            },
        ) {
            extensionsOpen = false
            refreshSources(null)
        }
    val (color, onColor) = getTopAppBarColor(true, false)

    FlexibleTopBar(
        scrollBehavior = scrollBehavior,
        colors =
            FlexibleTopBarColors(
                containerColor = color,
                scrolledContainerColor = Color.Transparent,
            ),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = Size.small)
                    .heightIn(Size.appBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppBarActions(
                actions =
                    listOf(
                        AppBar.Action(
                            title = UiText.StringResource(R.string.mi_sources),
                            icon = Icons.Outlined.Public,
                            onClick = { sourcesOpen = true },
                        ),
                        AppBar.Action(
                            title = UiText.StringResource(R.string.mi_extensions),
                            icon = Icons.Outlined.Extension,
                            onClick = { extensionsOpen = true },
                        ),
                    ),
            )
            if (browseScreenState.incognitoMode) IncognitoIcon()
            AutoSizeText(
                text = browseScreenState.title.asString(),
                style = MaterialTheme.typography.titleLarge.copy(color = onColor),
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            AppBarActions(
                actions =
                    listOf(
                        AppBar.Action(
                            title = UiText.StringResource(R.string.settings),
                            icon = Icons.Outlined.Tune,
                            onClick = openSheetClick,
                        ),
                        mainDropDown,
                    ),
            )
        }
    }
}
