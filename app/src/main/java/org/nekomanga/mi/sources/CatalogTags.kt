package org.nekomanga.mi.sources

import androidx.compose.ui.state.ToggleableState
import eu.kanade.tachiyomi.source.model.Filter
import org.nekomanga.domain.filter.DexFilters
import org.nekomanga.domain.filter.Filter.TagSelection

internal fun DexFilters.selectedTags() = buildMap {
    tags.filter { it.state != ToggleableState.Off }.forEach { put(it.tag.prettyPrint, it.state) }
    putAll(customTags)
}

internal fun DexFilters.changeTags(changes: Map<String, ToggleableState>): TagSelection {
    val custom = customTags.toMutableMap()
    val standard = tags.toMutableList()
    for ((name, state) in changes) {
        val index = standard.indexOfFirst { it.tag.prettyPrint.equals(name, true) }
        if (index >= 0) standard[index] = standard[index].copy(state = state)
        else {
            val key = custom.keys.firstOrNull { it.equals(name, true) } ?: name
            if (state == ToggleableState.Off) custom.remove(key) else custom[key] = state
        }
    }
    return TagSelection(standard, custom)
}

internal fun splitTags(input: String): Pair<List<String>, String> {
    val parts = input.split(',', '\n', '\r', '，')
    return parts
        .dropLast(1)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() } to parts.last()
}

private val tagLabels =
    setOf(
        "tag",
        "tags",
        "genre",
        "genres",
        "theme",
        "themes",
        "теги",
        "тэги",
        "жанр",
        "жанры",
        "темы",
        "метки",
        "géneros",
        "gêneros",
        "etiquetas",
    )

private fun Filter<*>.isTagLabel() = name.trim().removeSuffix(":").trim().lowercase() in tagLabels

internal fun Filter<*>.isTagGroup() =
    this is Filter.Group<*> &&
        isTagLabel() &&
        state.isNotEmpty() &&
        state.all { it is Filter.TriState || it is Filter.CheckBox }

// Only explicit tag fields qualify. A generic search box cannot express tag semantics.
internal class CatalogTags(fields: List<Filter<*>>) {
    private val choices =
        buildList<Filter<*>> {
                fun visit(group: List<Filter<*>>, inside: Boolean) {
                    for (field in group) when (field) {
                        is Filter.Group<*> ->
                            visit(
                                field.state.filterIsInstance<Filter<*>>(),
                                inside || field.isTagLabel(),
                            )
                        is Filter.TriState,
                        is Filter.CheckBox -> if (inside) add(field)
                        else -> Unit
                    }
                }
                visit(fields, false)
            }
            .groupBy { it.name.trim().lowercase() }
            .values
            .mapNotNull { it.singleOrNull() }
    private val text = fields.filterIsInstance<Filter.Text>().singleOrNull { it.isTagLabel() }
    val names = choices.map { it.name.trim() }

    private fun find(name: String) = choices.firstOrNull { it.name.trim().equals(name, true) }

    fun unsupported(tags: Map<String, ToggleableState>): List<String> {
        val free = tags.keys.filter { find(it) == null }
        return tags
            .filter { (name, state) ->
                when (find(name)) {
                    is Filter.TriState -> false
                    is Filter.CheckBox -> state != ToggleableState.On
                    else ->
                        text == null ||
                            free.size != 1 ||
                            state != ToggleableState.On ||
                            (text.state.isNotBlank() && !text.state.equals(name, true))
                }
            }
            .keys
            .toList()
    }

    fun applyToSource(tags: Map<String, ToggleableState>): Boolean {
        if (unsupported(tags).isNotEmpty()) return false
        tags.forEach { (name, state) ->
            when (val choice = find(name)) {
                is Filter.TriState -> choice.state = if (state == ToggleableState.On) 1 else 2
                is Filter.CheckBox -> choice.state = true
                else -> text?.state = name
            }
        }
        return true
    }
}
