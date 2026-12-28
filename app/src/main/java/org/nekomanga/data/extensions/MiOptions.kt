package org.nekomanga.data.extensions

import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import tachiyomi.core.preference.Preference
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class MiOptions(helper: PreferencesHelper = Injekt.get()) {
    private val store = helper.preferenceStore
    val language = store.getBoolean("mi_badge_language", true)
    val hideSingle = store.getBoolean("mi_hide_single", false)
    val hideDex = store.getBoolean("mi_hide_dex", false)
    val position = store.getInt("mi_badge_position", 0)
    val size = store.getInt("mi_badge_size", 1)
    val timeout = store.getInt("mi_timeout", 5)
    val dates = store.getInt("mi_dates_timeout", 3)
    val parallel = store.getInt("mi_parallel", 4)
    val cacheMinutes = store.getInt("mi_collection_minutes", 2)
    val saver = store.getBoolean("mi_saver", false)
    val automatic = store.getBoolean("mi_extension_auto", true)
    val hours = store.getInt("mi_extension_hours", 24)
    val notifications = store.getBoolean("mi_extension_notify", true)
    val wifi = store.getBoolean("mi_extension_wifi", false)
    val languagesOnly = store.getBoolean("mi_extension_languages", false)
    val unavailable = store.getBoolean("mi_extension_unavailable", true)

    val alternativeSources = store.getBoolean("mi_alternative_sources", true)
    val alternativePosition = store.getInt("mi_alternative_position", 0)
    val seriesPosition = store.getInt("mi_series_position", 0)
    val healthOnOpen = store.getBoolean("mi_health_on_open", false)
    val healthHours = store.getInt("mi_health_hours", 0)
    val healthWifi = store.getBoolean("mi_health_wifi", true)
    val healthCharging = store.getBoolean("mi_health_charging", false)

    private val options =
        listOf<Preference<*>>(
            helper.showLibrarySourceBadges(),
            helper.showBrowseSourceBadges(),
            language,
            hideSingle,
            hideDex,
            position,
            size,
            timeout,
            dates,
            parallel,
            cacheMinutes,
            saver,
            automatic,
            hours,
            notifications,
            wifi,
            languagesOnly,
            unavailable,
            alternativeSources,
            alternativePosition,
            seriesPosition,
            healthOnOpen,
            healthHours,
            healthWifi,
            healthCharging,
        )

    fun reset() = options.forEach { it.delete() }
}
