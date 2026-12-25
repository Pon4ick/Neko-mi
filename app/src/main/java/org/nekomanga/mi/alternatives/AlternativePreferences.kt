package org.nekomanga.mi.alternatives

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import java.util.Locale
import org.nekomanga.R
import org.nekomanga.presentation.theme.Size

@Composable
internal fun AlternativePreferences(
    state: AlternativesState,
    save: (AlternativeSettings) -> Unit,
    close: () -> Unit,
) {
    // Neko currently ships only the default English UI resources.
    val uiLocale =
        LocalConfiguration.current.locales[0]?.takeIf { it.language == Locale.ENGLISH.language }
            ?: Locale.ENGLISH
    fun languageName(code: String): String =
        Locale.forLanguageTag(code).getDisplayName(uiLocale).ifBlank { code.uppercase(uiLocale) }

    var automatic by rememberSaveable { mutableStateOf(state.settings.automatic) }
    var languages by rememberSaveable { mutableStateOf(state.settings.languages.toList()) }
    var sources by rememberSaveable { mutableStateOf(state.settings.sources.toList()) }
    val available = remember(state.sources) { state.sources.sortedBy { it.name.lowercase() } }
    val codes = remember(available) { available.flatMap { it.languages }.distinct().sorted() }
    val missingLanguages = remember(codes, languages) { languages - codes.toSet() }
    val missingSources =
        remember(available, sources) {
            sources - available.map { it.key }.toSet()
        }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Size.medium)) {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                item {
                    Text(
                        stringResource(R.string.alt_settings),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Size.huge).toggleable(
                            automatic,
                            role = Role.Switch,
                        ) {
                            automatic = it
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Size.small),
                    ) {
                        Text(stringResource(R.string.alt_auto), Modifier.weight(1f))
                        Switch(checked = automatic, onCheckedChange = null)
                    }
                    Text(
                        stringResource(R.string.alt_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FilterHeading(stringResource(R.string.alt_languages), languages.size) {
                        languages = emptyList()
                    }
                }
                items(missingLanguages, key = { "missing-language:$it" }) { code ->
                    FilterChoice(
                        stringResource(R.string.alt_missing_filter, languageName(code)),
                        true,
                    ) {
                        languages = languages - code
                    }
                }
                items(codes, key = { "language:$it" }) { code ->
                    FilterChoice(languageName(code), code in languages) {
                        languages = if (it) languages + code else languages - code
                    }
                }
                item {
                    FilterHeading(stringResource(R.string.alt_sources), sources.size) {
                        sources = emptyList()
                    }
                }
                items(missingSources, key = { "missing-source:$it" }) { key ->
                    val name =
                        if (':' in key)
                            stringResource(
                                R.string.alt_source,
                                key.substringBefore(':'),
                                key.substringAfterLast(':'),
                            )
                        else key
                    FilterChoice(stringResource(R.string.alt_missing_filter, name), true) {
                        sources = sources - key
                    }
                }
                items(available, key = { it.key }) { source ->
                    FilterChoice(
                        stringResource(R.string.alt_source, source.name, source.languageLabel()),
                        source.key in sources,
                    ) {
                        sources = if (it) sources + source.key else sources - source.key
                    }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = Size.small),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) }
                Button(
                    onClick = {
                        save(AlternativeSettings(automatic, languages.toSet(), sources.toSet()))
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
private fun FilterHeading(label: String, count: Int, clear: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = clear, enabled = count > 0) {
            Text(
                if (count == 0) stringResource(R.string.alt_any)
                else stringResource(R.string.alt_clear, count),
            )
        }
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Size.huge)
            .toggleable(selected, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Size.small),
    ) {
        Checkbox(selected, null)
        Text(label)
    }
}
