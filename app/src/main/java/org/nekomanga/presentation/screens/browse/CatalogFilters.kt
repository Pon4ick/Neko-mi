package org.nekomanga.presentation.screens.browse

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import eu.kanade.tachiyomi.source.model.Filter
import org.nekomanga.R
import org.nekomanga.mi.sources.isTagGroup
import org.nekomanga.presentation.components.SearchableFilterGroup
import org.nekomanga.presentation.components.TriStateFilterChip
import org.nekomanga.presentation.theme.Size

// Keep extension subclasses intact. Some sources cast each filter to their own type.
internal fun List<Filter<*>>.applySelection(selection: Bundle, prefix: String = "") {
    forEachIndexed { index, filter ->
        val key = "$prefix$index:${filter.name}"
        if (filter is Filter.Group<*>)
            filter.state.filterIsInstance<Filter<*>>().applySelection(selection, "$key/")
        if (!selection.containsKey(key)) return@forEachIndexed
        when (filter) {
            is Filter.Text -> filter.state = selection.getString(key).orEmpty()
            is Filter.CheckBox -> filter.state = selection.getBoolean(key)
            is Filter.Select<*> ->
                selection
                    .getInt(key)
                    .takeIf { it in filter.values.indices }
                    ?.let { filter.state = it }
            is Filter.TriState -> filter.state = selection.getInt(key)
            is Filter.Sort ->
                selection
                    .getInt(key)
                    .takeIf { it in filter.values.indices }
                    ?.let {
                        filter.state = Filter.Sort.Selection(it, selection.getBoolean("$key/asc"))
                    }
            else -> Unit
        }
    }
}

@Composable
internal fun CatalogFilters(
    filters: List<Filter<*>>,
    selection: Bundle,
    close: () -> Unit,
    apply: (Bundle) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(selection) }
    var query by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.mi_catalog_filters)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Size.small),
            ) {
                TextButton({ draft = Bundle() }) { Text(stringResource(R.string.reset)) }
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.search)) },
                )
                FilterFields(filters, draft, "", query.trim()) { draft = it }
            }
        },
        confirmButton = { TextButton({ apply(draft) }) { Text(stringResource(R.string.search)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun Filter<*>.matchesQuery(query: String): Boolean =
    name.contains(query, true) ||
        when (this) {
            is Filter.Group<*> -> state.filterIsInstance<Filter<*>>().any { it.matchesQuery(query) }
            is Filter.Sort -> values.any { it.contains(query, true) }
            is Filter.Select<*> -> values.any { it.toString().contains(query, true) }
            else -> false
        }

@Composable
internal fun FilterFields(
    filters: List<Filter<*>>,
    draft: Bundle,
    prefix: String,
    query: String,
    sharedTags: List<String> = emptyList(),
    change: (Bundle) -> Unit,
) {
    filters.forEachIndexed { index, filter ->
        val key = "$prefix$index:${filter.name}"
        if (!filter.matchesQuery(query)) return@forEachIndexed
        fun update(block: Bundle.() -> Unit) = change(Bundle(draft).apply(block))
        when (filter) {
            is Filter.Header -> Text(filter.name, style = MaterialTheme.typography.titleMedium)
            is Filter.Separator -> HorizontalDivider()
            is Filter.Group<*> -> {
                if (
                    filter.isTagGroup() &&
                        filter.state.filterIsInstance<Filter<*>>().all {
                            it.name.trim() in sharedTags
                        }
                )
                    return@forEachIndexed
                SearchableFilterGroup(
                    filter.name.ifBlank { stringResource(R.string.tag) },
                    draft.keySet().any { it.startsWith("$key/") },
                ) { localQuery ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Size.small)) {
                        FilterFields(
                            filter.state.filterIsInstance<Filter<*>>(),
                            draft,
                            "$key/",
                            localQuery,
                            sharedTags,
                            change,
                        )
                    }
                }
            }
            is Filter.Text ->
                OutlinedTextField(
                    draft.getString(key) ?: filter.state,
                    { update { putString(key, it) } },
                    Modifier.fillMaxWidth(),
                    label = { Text(filter.name) },
                )
            is Filter.CheckBox -> {
                val checked = draft.getBoolean(key, filter.state)
                FilterChip(
                    checked,
                    { update { putBoolean(key, !checked) } },
                    label = { Text(filter.name) },
                )
            }
            is Filter.TriState -> {
                val state = draft.getInt(key, filter.state)
                TriStateFilterChip(
                    state =
                        when (state) {
                            1 -> ToggleableState.On
                            2 -> ToggleableState.Indeterminate
                            else -> ToggleableState.Off
                        },
                    toggleState = { next ->
                        update {
                            putInt(
                                key,
                                when (next) {
                                    ToggleableState.On -> 1
                                    ToggleableState.Indeterminate -> 2
                                    ToggleableState.Off -> 0
                                },
                            )
                        }
                    },
                    name = filter.name,
                )
            }
            is Filter.Select<*>,
            is Filter.Sort -> {
                val sort = filter as? Filter.Sort
                val select = filter as? Filter.Select<*>
                val current = draft.getInt(key, sort?.state?.index ?: select?.state ?: -1)
                val ascending = draft.getBoolean("$key/asc", sort?.state?.ascending ?: false)
                SearchableFilterGroup(filter.name, draft.containsKey(key), searchable = false) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Size.small)) {
                        (sort?.values ?: select!!.values).forEachIndexed { i, value ->
                            if (
                                filter.name.contains(query, true) ||
                                    value.toString().contains(query, true)
                            )
                                FilterChip(
                                    current == i,
                                    {
                                        update {
                                            putInt(key, i)
                                            if (sort != null)
                                                putBoolean("$key/asc", current == i && !ascending)
                                        }
                                    },
                                    label = {
                                        Text(
                                            value.toString() +
                                                if (sort == null || current != i) ""
                                                else if (ascending) " ↑" else " ↓",
                                        )
                                    },
                                )
                        }
                    }
                }
            }
        }
    }
}
