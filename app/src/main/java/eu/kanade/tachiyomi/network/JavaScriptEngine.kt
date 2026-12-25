// Adapted from Mihon core/common (Apache-2.0) for Injekt.
package eu.kanade.tachiyomi.network

import android.content.Context
import app.cash.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class JavaScriptEngine(@Suppress("UNUSED_PARAMETER") context: Context) {
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> evaluate(script: String): T =
        withContext(Dispatchers.Default) {
            QuickJs.create().use { it.evaluate(script) as T }
        }
}
