package org.nekomanga.data.extensions

import android.content.Context
import androidx.core.content.edit
import org.nekomanga.mi.storage.SourceBindings

internal class SourceOptions(context: Context) {
    private val prefs = context.getSharedPreferences("extension_sources", Context.MODE_PRIVATE)

    fun key(id: Long) = SourceBindings[id]?.sourceKey

    fun name(id: Long) = SourceBindings[id]?.name

    // A display hint only. Source access still requires fresh discovery and trust checks.
    var badgeCatalogKeys: Set<String>
        get() = prefs.getStringSet("badge_catalog_keys", null).orEmpty()
        set(value) {
            if (value != badgeCatalogKeys) prefs.edit { putStringSet("badge_catalog_keys", value) }
        }

    fun hasEnabledCatalog(): Boolean {
        val excluded = disabled
        return badgeCatalogKeys.any { it !in excluded }
    }

    var disabled: Set<String>
        get() = prefs.getStringSet("disabled", null).orEmpty()
        set(value) {
            val previous = disabled
            prefs.edit { putStringSet("disabled", value) }
            for (key in (previous - value) + (value - previous)) {
                key.substringAfterLast(':').toLongOrNull()?.let(ExtensionTitles::invalidate)
            }
        }

    var language: String?
        get() = prefs.getString("language", null)
        set(value) = prefs.edit { putString("language", value) }
}

internal fun ExtensionIdentity.sourceKey(sourceId: Long) = "$id:$signer:$sourceId"
