package org.nekomanga.mi.compatibility

import android.content.Context
import androidx.core.content.edit

internal object SourceCompatibility {
    fun tracksOmissions(id: Long, key: String?) =
        id == 6111047689498497237L &&
            key?.substringBefore(':') == "eu.kanade.tachiyomi.extension.ru.mangalib"

    fun afterWebView(context: Context, id: Long, key: String?) {
        // MangaLib 1.6.4 consults this cache before WebView. Keep manual credentials intact.
        if (tracksOmissions(id, key)) {
            context.getSharedPreferences("source_$id", Context.MODE_PRIVATE).edit {
                remove("TokenStore")
            }
        }
    }
}
