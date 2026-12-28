package org.nekomanga.presentation.screens.settings.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import kotlin.math.roundToInt
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionUpdateWorker
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.domain.reader.ReaderPreferences
import org.nekomanga.mi.alternatives.AlternativePreferences
import org.nekomanga.mi.appearance.interfaceFontPreference
import org.nekomanga.mi.health.HealthWorker
import org.nekomanga.presentation.components.dialog.ConfirmationDialog
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle
import org.nekomanga.presentation.screens.Screens.Settings.MiSection
import org.nekomanga.presentation.screens.browse.CatalogRuntime
import org.nekomanga.presentation.screens.settings.Preference
import org.nekomanga.presentation.screens.settings.Preference.PreferenceItem
import org.nekomanga.presentation.screens.settings.widgets.SearchTerm
import org.nekomanga.presentation.theme.Size
import tachiyomi.core.preference.Preference as Pref
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal val MiSection.titleRes: Int
    get() =
        when (this) {
            MiSection.Appearance -> R.string.appearance
            MiSection.Performance -> R.string.mi_performance
            MiSection.Extensions -> R.string.mi_extensions
            MiSection.Sources -> R.string.mi_sources
            MiSection.Diagnostics -> R.string.mi_diagnostics
            MiSection.Reader -> R.string.reader
        }

internal class NekoMiSettingsScreen(
    private val section: MiSection,
    incognitoMode: Boolean,
    private val preferences: PreferencesHelper,
    onNavigationIconClick: (() -> Unit)?,
) : SearchableSettings(onNavigationIconClick, incognitoMode) {
    override fun getTitleRes(): Int = section.titleRes

    @Composable
    override fun getPreferences(): List<Preference> {
        val options = remember { MiOptions(preferences) }
        val auto by options.automatic.collectAsStateWithLifecycle()
        var tool by rememberSaveable { mutableStateOf<Int?>(null) }
        fun schedule() = ExtensionUpdateWorker.schedule(preferences.context.applicationContext)
        tool?.let { id ->
            if (id == R.string.mi_reset)
                ConfirmationDialog(
                    title = stringResource(id),
                    body = stringResource(R.string.mi_reset_info),
                    onDismiss = { tool = null },
                    onConfirm = {
                        options.reset()
                        HealthWorker.schedule(preferences.context)
                        CatalogRuntime.clear()
                        schedule()
                        tool = null
                    },
                )
            else if (id == R.string.alt_title || id == R.string.alt_parts)
                AlternativePreferences(parts = id == R.string.alt_parts) { tool = null }
            else SourceTools(id) { tool = null }
        }
        @Composable
        fun toggle(pref: Pref<Boolean>, id: Int, summary: Int? = null, worker: Boolean = false) =
            PreferenceItem.SwitchPreference(
                pref,
                stringResource(id),
                summary?.let { stringResource(it) },
                enabled = !worker || auto || pref === options.automatic,
                onValueChanged = { value ->
                    if (worker) {
                        pref.set(value)
                        schedule()
                    }
                    !worker
                },
            )
        @Composable
        fun numbers(pref: Pref<Int>, id: Int, unit: Int?, vararg values: Int) =
            PreferenceItem.CustomPreference(stringResource(id)) {
                val saved by pref.collectAsStateWithLifecycle()
                val choices = (values.toList() + saved).distinct().sorted()
                var index by remember(saved, choices) { mutableStateOf(choices.indexOf(saved)) }
                val value = choices[index]
                val label = stringResource(id)
                val display = if (unit == null) value.toString() else stringResource(unit, value)
                Column(Modifier.padding(horizontal = Size.medium, vertical = Size.small)) {
                    Text(display)
                    Slider(
                        value = index.toFloat(),
                        onValueChange = { index = it.roundToInt() },
                        valueRange = 0f..choices.lastIndex.toFloat(),
                        steps = choices.size - 2,
                        enabled = pref !== options.hours || auto,
                        modifier =
                            Modifier.semantics {
                                contentDescription = label
                                stateDescription = display
                            },
                        onValueChangeFinished = {
                            val selected = choices[index]
                            if (saved != selected) {
                                pref.set(selected)
                                if (pref === options.hours) schedule()
                                if (pref === options.cacheMinutes) CatalogRuntime.clear()
                            }
                        },
                    )
                }
            }
        @Composable
        fun action(id: Int, summary: Int? = null) =
            PreferenceItem.TextPreference(
                title = stringResource(id),
                subtitle = summary?.let { stringResource(it) },
                onClick = { tool = id },
            )
        @Composable
        fun group(id: Int, vararg items: PreferenceItem<out Any>) =
            Preference.PreferenceGroup(stringResource(id), preferenceItems = items.toList())

        return with(options) {
            when (section) {
                MiSection.Sources ->
                    listOf(
                        group(
                            R.string.general,
                            toggle(
                                alternativeSources,
                                R.string.alt_title,
                                R.string.alt_enabled_info,
                            ),
                        ),
                        group(
                            R.string.health_settings,
                            toggle(
                                healthOnOpen,
                                R.string.health_on_open,
                                R.string.health_on_open_info,
                            ),
                        ),
                    )
                MiSection.Reader -> {
                    val reader = remember { Injekt.get<ReaderPreferences>() }
                    listOf(
                        group(
                            R.string.general,
                            toggle(
                                reader.pageBookmarks(),
                                R.string.mi_pages,
                                R.string.mi_pages_summary,
                            ),
                        ),
                        group(
                            R.string.default_reading_mode,
                            toggle(
                                reader.detectWebtoonPages(),
                                R.string.detect_webtoon_pages,
                                R.string.detect_webtoon_pages_summary,
                            ),
                            numbers(
                                reader.webtoonPageThreshold(),
                                R.string.webtoon_page_threshold,
                                R.string.webtoon_page_count,
                                1,
                                2,
                                3,
                                4,
                                5,
                            ),
                        ),
                    )
                }
                MiSection.Appearance ->
                    listOf(
                        group(
                            R.string.general,
                            interfaceFontPreference(),
                        ),
                        group(
                            R.string.alt_settings,
                            action(R.string.alt_title),
                            action(R.string.alt_parts),
                        ),
                        group(
                            R.string.mi_source_badges,
                            toggle(
                                preferences.showLibrarySourceBadges(),
                                R.string.mi_library_source_badges,
                                R.string.mi_library_source_badges_summary,
                            ),
                            toggle(
                                preferences.showBrowseSourceBadges(),
                                R.string.mi_browse_source_badges,
                                R.string.mi_browse_source_badges_summary,
                            ),
                            toggle(language, R.string.mi_badge_language),
                            toggle(hideSingle, R.string.mi_hide_single),
                            toggle(hideDex, R.string.mi_hide_dex),
                            PreferenceItem.ListPreference(
                                position,
                                stringResource(R.string.mi_badge_position),
                                entries =
                                    mapOf(
                                        0 to stringResource(R.string.mi_start),
                                        1 to stringResource(R.string.mi_center),
                                        2 to stringResource(R.string.mi_end),
                                    ),
                            ),
                            PreferenceItem.ListPreference(
                                size,
                                stringResource(R.string.mi_badge_size),
                                entries =
                                    mapOf(
                                        0 to stringResource(R.string.mi_small),
                                        1 to stringResource(R.string.mi_regular),
                                        2 to stringResource(R.string.mi_large),
                                    ),
                            ),
                        ),
                    )
                MiSection.Performance ->
                    listOf(
                        group(
                            R.string.mi_requests,
                            numbers(
                                timeout,
                                R.string.mi_load_budget,
                                R.string.mi_secs,
                                3,
                                5,
                                10,
                                15,
                                30,
                            ),
                            numbers(
                                dates,
                                R.string.mi_date_budget,
                                R.string.mi_secs,
                                1,
                                2,
                                3,
                                5,
                                10,
                                15,
                                30,
                            ),
                            numbers(parallel, R.string.mi_parallel, null, 2, 4, 6, 8),
                        ),
                        group(
                            R.string.mi_traffic,
                            numbers(
                                cacheMinutes,
                                R.string.mi_cache_time,
                                R.string.mi_mins,
                                0,
                                2,
                                5,
                                10,
                                15,
                                30,
                                60,
                            ),
                            toggle(saver, R.string.mi_saver, R.string.mi_saver_info),
                        ),
                    )
                MiSection.Extensions ->
                    listOf(
                        group(
                            R.string.mi_catalog_settings,
                            toggle(languagesOnly, R.string.mi_languages_only),
                            toggle(unavailable, R.string.mi_unavailable_toggle),
                        ),
                        group(
                            R.string.mi_update_settings,
                            toggle(automatic, R.string.mi_auto, worker = true),
                            numbers(
                                hours,
                                R.string.mi_interval,
                                R.string.mi_hours,
                                6,
                                12,
                                24,
                                48,
                                168,
                            ),
                            toggle(notifications, R.string.mi_notify, worker = true),
                            toggle(wifi, R.string.mi_wifi, worker = true),
                        ),
                        group(
                            R.string.mi_security,
                            action(R.string.mi_manage_trust),
                        ),
                    )
                MiSection.Diagnostics ->
                    listOf(
                        group(
                            R.string.mi_tools,
                            action(R.string.mi_probe),
                            action(R.string.mi_clear_source),
                            action(R.string.mi_errors, R.string.mi_log_info),
                        ),
                        group(
                            R.string.mi_maintenance,
                            action(R.string.mi_reset),
                        ),
                    )
            }
        }
    }

    companion object {
        @Composable
        fun getSearchTerms(section: MiSection) =
            when (section) {
                MiSection.Sources -> listOf(R.string.alt_title, R.string.health_on_open)
                MiSection.Reader ->
                    listOf(
                        R.string.mi_pages,
                        R.string.detect_webtoon_pages,
                        R.string.webtoon_page_threshold,
                    )
                MiSection.Appearance ->
                    listOf(
                        R.string.mi_interface_font,
                        R.string.mi_library_source_badges,
                        R.string.mi_browse_source_badges,
                        R.string.mi_badge_language,
                        R.string.mi_hide_single,
                        R.string.mi_hide_dex,
                        R.string.alt_title,
                        R.string.alt_parts,
                        R.string.alt_types,
                        R.string.mi_badge_position,
                        R.string.mi_badge_size,
                    )
                MiSection.Performance ->
                    listOf(
                        R.string.mi_load_budget,
                        R.string.mi_date_budget,
                        R.string.mi_parallel,
                        R.string.mi_cache_time,
                        R.string.mi_saver,
                    )
                MiSection.Extensions ->
                    listOf(
                        R.string.mi_auto,
                        R.string.mi_interval,
                        R.string.mi_notify,
                        R.string.mi_wifi,
                        R.string.mi_languages_only,
                        R.string.mi_unavailable_toggle,
                        R.string.mi_manage_trust,
                    )
                MiSection.Diagnostics ->
                    listOf(
                        R.string.mi_probe,
                        R.string.mi_clear_source,
                        R.string.mi_errors,
                        R.string.mi_reset,
                    )
            }.map {
                SearchTerm(stringResource(it), group = stringResource(section.titleRes))
            }
    }
}
