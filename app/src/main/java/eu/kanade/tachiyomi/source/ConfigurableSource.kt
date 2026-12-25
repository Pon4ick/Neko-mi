package eu.kanade.tachiyomi.source

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

interface ConfigurableSource : Source {
    fun setupPreferenceScreen(screen: PreferenceScreen)

    fun getSourcePreferences(): SharedPreferences = sourcePreferences(preferenceKey())
}

fun ConfigurableSource.preferenceKey() = "source_$id"

fun ConfigurableSource.sourcePreferences() = sourcePreferences(preferenceKey())

fun sourcePreferences(key: String): SharedPreferences =
    Injekt.get<Application>().getSharedPreferences(key, Context.MODE_PRIVATE)
