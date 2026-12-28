package org.nekomanga.mi.alternatives

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.presentation.components.CheckboxRow
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.screens.browse.activeCatalogs
import org.nekomanga.presentation.screens.settings.widgets.ListPreferenceWidget
import org.nekomanga.presentation.screens.settings.widgets.SwitchPreferenceWidget
import org.nekomanga.presentation.screens.settings.widgets.TextPreferenceWidget
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun SharedPreferences.discoverySettings(): AlternativeSettings {
    val automatic = getBoolean("automatic", true)
    val languages = getStringSet("languages", null).orEmpty().toSet()
    val sources = getStringSet("sources", null).orEmpty().toSet()
    val saved = getStringSet("relations", null)
    val relations =
        if (saved != null)
            Relation.entries.filter { it.name in saved }.toSet().ifEmpty { defaultRelations }
        else
            buildSet {
                addAll(defaultRelations)
                if (!getBoolean("sides", true))
                    removeAll(setOf(Relation.SIDE, Relation.SPIN_OFF, Relation.OTHER))
                if (getBoolean("adaptations", false)) add(Relation.ADAPTATION)
            }
    return AlternativeSettings(
        automatic,
        languages,
        sources,
        series = getBoolean("series", true),
        relations = relations,
        allSeriesSources = getBoolean("allSeriesSources", true),
        dexAliases = getBoolean("dexAliases", true),
        showAlternatives = getBoolean("showAlternatives", true),
        seriesAutomatic = getBoolean("seriesAutomatic", automatic),
        seriesLanguages = getStringSet("seriesLanguages", null)?.toSet() ?: languages,
        seriesSources = getStringSet("seriesSources", null)?.toSet() ?: sources,
    )
}

@Composable
internal fun AlternativePreferences(
    parts: Boolean,
    available: List<AlternativeSource>? = null,
    close: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val store = remember { context.discoveryOptions() }
    val settings = remember { store.discoverySettings() }
    val positionPref =
        remember(parts) { MiOptions().run { if (parts) seriesPosition else alternativePosition } }
    var position by rememberSaveable { mutableIntStateOf(positionPref.get()) }
    var visible by rememberSaveable {
        mutableStateOf(if (parts) settings.series else settings.showAlternatives)
    }
    var automatic by rememberSaveable {
        mutableStateOf(if (parts) settings.seriesAutomatic else settings.automatic)
    }
    var allSources by rememberSaveable { mutableStateOf(settings.allSeriesSources) }
    var aliases by rememberSaveable { mutableStateOf(settings.dexAliases) }
    var relations by rememberSaveable { mutableStateOf(settings.relations.map { it.name }) }
    var languages by rememberSaveable {
        mutableStateOf((if (parts) settings.seriesLanguages else settings.languages).toList())
    }
    var sources by rememberSaveable {
        mutableStateOf((if (parts) settings.seriesSources else settings.sources).toList())
    }
    val providers by
        produceState(available.orEmpty(), available) {
            if (available == null)
                value =
                    withContext(Dispatchers.IO) {
                        catalogs(
                                context,
                                context.activeCatalogs(emptyList()),
                                Injekt.get<MangaDexPreferences>(),
                            )
                            .map { it.info }
                    }
        }
    val positions =
        mapOf(
            0 to stringResource(R.string.alt_under_tags),
            1 to stringResource(R.string.alt_before_chapters),
        )
    ModalBottomSheet(
        onDismissRequest = close,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = Size.none,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.padding(Size.medium),
            verticalArrangement = Arrangement.spacedBy(Size.tiny),
        ) {
            Text(
                stringResource(if (parts) R.string.alt_parts else R.string.alt_title),
                Modifier.padding(bottom = Size.smedium),
                style = MaterialTheme.typography.titleLarge,
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Size.tiny),
            ) {
                ExpressiveListCard(listCardType = ListCardType.Top) {
                    SwitchPreferenceWidget(
                        title = stringResource(R.string.alt_visible),
                        icon = Icons.Outlined.Visibility,
                        checked = visible,
                    ) {
                        visible = it
                    }
                }
                SettingsRow {
                    ListPreferenceWidget(
                        value = position,
                        title = stringResource(R.string.alt_position),
                        subtitle = positions[position],
                        icon = Icons.Outlined.ViewAgenda,
                        entries = positions,
                        onValueChange = { position = it },
                    )
                }
                SettingsRow {
                    SwitchPreferenceWidget(
                        title = stringResource(R.string.alt_auto),
                        icon = Icons.Outlined.Sync,
                        checked = automatic,
                    ) {
                        automatic = it
                    }
                }
                if (parts) {
                    SettingsRow {
                        Selection(
                            R.string.alt_types,
                            Icons.Outlined.FilterList,
                            Relation.entries.associate { it.name to stringResource(it.label) },
                            relations,
                            required = true,
                        ) {
                            relations = it
                        }
                    }
                    SettingsRow {
                        SwitchPreferenceWidget(
                            title = stringResource(R.string.alt_all_series),
                            icon = Icons.Outlined.Public,
                            checked = allSources,
                        ) {
                            allSources = it
                        }
                    }
                } else
                    SettingsRow {
                        SwitchPreferenceWidget(
                            title = stringResource(R.string.alt_dex_aliases),
                            icon = Icons.Outlined.Translate,
                            checked = aliases,
                        ) {
                            aliases = it
                        }
                    }
                SettingsRow {
                    val codes = providers.flatMap { it.languages }.distinct().sorted()
                    Selection(
                        R.string.alt_languages,
                        Icons.Outlined.Language,
                        codes.associateWith {
                            Locale.forLanguageTag(it).getDisplayName(Locale.ENGLISH).ifBlank { it }
                        },
                        languages,
                    ) {
                        languages = it
                    }
                }
                ExpressiveListCard(listCardType = ListCardType.Bottom) {
                    Selection(
                        R.string.alt_sources,
                        Icons.Outlined.Extension,
                        providers
                            .sortedBy { it.name.lowercase() }
                            .associate {
                                it.key to
                                    stringResource(R.string.alt_source, it.name, it.languageLabel())
                            },
                        sources,
                    ) {
                        sources = it
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Size.small),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) }
                Button(
                    onClick = {
                        if (positionPref.get() != position) positionPref.set(position)
                        store.edit {
                            if (parts) {
                                putBoolean("series", visible)
                                putBoolean("allSeriesSources", allSources)
                                putStringSet("relations", relations.toSet())
                            } else {
                                putBoolean("showAlternatives", visible)
                                putBoolean("dexAliases", aliases)
                                putBoolean("automatic", automatic)
                                putStringSet("languages", languages.toSet())
                                putStringSet("sources", sources.toSet())
                            }
                            // Freeze the old shared values on first edit, before the two rows
                            // diverge.
                            putBoolean(
                                "seriesAutomatic",
                                if (parts) automatic else settings.seriesAutomatic,
                            )
                            putStringSet(
                                "seriesLanguages",
                                if (parts) languages.toSet() else settings.seriesLanguages,
                            )
                            putStringSet(
                                "seriesSources",
                                if (parts) sources.toSet() else settings.seriesSources,
                            )
                        }
                        close()
                    },
                ) {
                    Text(stringResource(R.string.alt_apply))
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(content: @Composable () -> Unit) {
    ExpressiveListCard(listCardType = ListCardType.Center, content = content)
}

@Composable
private fun Selection(
    title: Int,
    icon: ImageVector,
    options: Map<String, String>,
    selected: List<String>,
    required: Boolean = false,
    change: (List<String>) -> Unit,
) {
    val label = stringResource(title)
    val entries =
        options +
            selected
                .filterNot { it in options }
                .associateWith { stringResource(R.string.alt_missing_filter, it) }
    var open by rememberSaveable { mutableStateOf(false) }
    TextPreferenceWidget(
        title = label,
        icon = icon,
        subtitle =
            if (selected.isEmpty() || required && selected.size == entries.size)
                stringResource(R.string.alt_any)
            else selected.joinToString { entries.getValue(it) },
        onPreferenceClick = { open = true },
    )
    if (!open) return
    var draft by rememberSaveable { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            LazyColumn {
                if (!required)
                    item {
                        TextButton(
                            onClick = { draft = emptyList() },
                            enabled = draft.isNotEmpty(),
                        ) {
                            Text(
                                if (draft.isEmpty()) stringResource(R.string.alt_any)
                                else stringResource(R.string.alt_clear, draft.size),
                            )
                        }
                    }
                items(entries.keys.toList(), key = { it }) { key ->
                    CheckboxRow(
                        modifier = Modifier.fillMaxWidth(),
                        rowText = entries.getValue(key),
                        checkedState = key in draft,
                        checkedChange = { draft = if (it) draft + key else draft - key },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) }
        },
        confirmButton = {
            TextButton(
                enabled = !required || draft.isNotEmpty(),
                onClick = {
                    change(draft)
                    open = false
                },
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}
