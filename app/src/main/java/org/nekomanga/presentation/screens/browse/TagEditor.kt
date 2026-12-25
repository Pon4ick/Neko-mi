package org.nekomanga.presentation.screens.browse

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import eu.kanade.tachiyomi.source.Source
import org.nekomanga.R
import org.nekomanga.domain.filter.DexFilters
import org.nekomanga.domain.filter.Filter
import org.nekomanga.mi.sources.CatalogTags
import org.nekomanga.mi.sources.changeTags
import org.nekomanga.mi.sources.selectedTags
import org.nekomanga.mi.sources.splitTags
import org.nekomanga.presentation.components.TriStateFilterChip
import org.nekomanga.presentation.theme.Size

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagEditor(
    filters: DexFilters,
    sources: Map<String, String>,
    catalog: (String) -> Source?,
    change: (Filter) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val selected = filters.selectedTags()
    val standard = filters.tags.map { it.tag.prettyPrint }
    val dex = sources.isEmpty() || DEX in sources
    Column(Modifier.fillMaxWidth().padding(horizontal = Size.small)) {
        val native =
            sources.entries
                .mapNotNull { (id, label) ->
                    if (id == DEX) return@mapNotNull null
                    val source = catalog(id) ?: return@mapNotNull null
                    key(id, source) {
                        val request = rememberRequest { CatalogTags(source.getFilterList()) }
                        if (request.error != 0) {
                            Text(label)
                            RequestStatus(request)
                        }
                        request.value?.let { id to it }
                    }
                }
                .toMap()
        val names = (standard + native.values.flatMap { it.names }).distinctBy { it.lowercase() }
        fun input(value: String) {
            val (tokens, rest) = splitTags(value)
            query = rest
            val additions =
                tokens
                    .filterNot { token -> selected.keys.any { it.equals(token, true) } }
                    .associate { token ->
                        (names.firstOrNull { it.equals(token, true) } ?: token) to
                            ToggleableState.On
                    }
            if (additions.isNotEmpty()) change(filters.changeTags(additions))
        }
        @Composable
        fun chip(name: String, state: ToggleableState) {
            val description =
                stringResource(
                    when (state) {
                        ToggleableState.On -> R.string.mi_include
                        ToggleableState.Indeterminate -> R.string.mi_exclude
                        else -> R.string.mi_ignore
                    },
                )
            TriStateFilterChip(
                state = state,
                name = name,
                modifier = Modifier.semantics { stateDescription = description },
                toggleState = { next ->
                    val canExclude =
                        dex && name in standard ||
                            native.values.any {
                                it.unsupported(mapOf(name to ToggleableState.Indeterminate))
                                    .isEmpty()
                            }
                    val newState =
                        if (next == ToggleableState.Indeterminate && !canExclude)
                            ToggleableState.Off
                        else next
                    change(filters.changeTags(mapOf(name to newState)))
                    if (state == ToggleableState.Off) query = ""
                },
            )
        }
        val interaction = remember { MutableInteractionSource() }
        val cursor = remember { BringIntoViewRequester() }
        val focused by interaction.collectIsFocusedAsState()
        val ime = WindowInsets.ime.getBottom(LocalDensity.current)
        LaunchedEffect(focused, selected, query, ime) {
            if (focused && ime > 0) {
                withFrameNanos {}
                cursor.bringIntoView()
            }
        }
        BasicTextField(
            value = query,
            onValueChange = ::input,
            modifier = Modifier.fillMaxWidth().padding(top = Size.small),
            interactionSource = interaction,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { input("$query,") }),
            textStyle =
                MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                OutlinedTextFieldDefaults.DecorationBox(
                    value = selected.keys.joinToString() + query,
                    enabled = true,
                    singleLine = selected.isEmpty() && query.isEmpty(),
                    visualTransformation = VisualTransformation.None,
                    interactionSource = interaction,
                    label = { Text(stringResource(R.string.search)) },
                    innerTextField = {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Size.tiny),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            selected.forEach { (name, state) -> key(name) { chip(name, state) } }
                            Box(
                                Modifier.widthIn(min = Size.large)
                                    .bringIntoViewRequester(cursor)
                                    .padding(vertical = Size.small),
                            ) {
                                inner()
                            }
                        }
                    },
                )
            },
        )
        val skipped = native.mapValues { it.value.unsupported(selected) }.toMutableMap()
        if (dex) skipped[DEX] = filters.customTags.keys.toList()
        skipped.entries
            .groupBy { it.value }
            .forEach { (missing, entries) ->
                if (missing.isNotEmpty())
                    Text(
                        stringResource(
                            R.string.mi_tags_skipped,
                            entries.joinToString { sources[it.key] ?: it.key },
                            missing.joinToString(),
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
            }
        val search = query.trim()
        if (search.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Size.small),
            ) {
                names
                    .filter { it.contains(search, ignoreCase = true) }
                    .forEach { name ->
                        key(name) {
                            chip(
                                name,
                                selected.entries.firstOrNull { it.key.equals(name, true) }?.value
                                    ?: ToggleableState.Off,
                            )
                        }
                    }
            }
        }
    }
}
