package org.nekomanga.mi.sources

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.source.Source
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import okio.ByteString.Companion.encodeUtf8
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.sourceKey
import org.nekomanga.mi.compatibility.SourceCompatibility
import tachiyomi.core.network.AndroidCookieJar

internal class SourceLoader(path: String, parent: ClassLoader, val identity: ExtensionIdentity) :
    PathClassLoader(path, parent)

internal object SourceProfiles {
    fun name(source: Source): String? {
        val loader = source.javaClass.classLoader as? SourceLoader ?: return null
        val key = loader.identity.sourceKey(source.id)
        // MangaLib reads localStorage in a WebView it constructs directly.
        if (SourceCompatibility.tracksOmissions(source.id, key)) return null
        return "mi_" + key.encodeUtf8().sha256().hex()
    }

    fun supported() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun attach(view: WebView, profile: String?) {
        if (profile == null) return
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(view, profile)
        } else error("WebView profiles unavailable")
    }

    // Only the profile lookup requires the UI thread. OkHttp uses the returned manager on IO.
    fun cookies(profile: String): CookieManager {
        fun lookup() =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager
            } else error("WebView profiles unavailable")
        if (Looper.myLooper() == Looper.getMainLooper()) return lookup()
        val task = FutureTask { lookup() }
        Handler(Looper.getMainLooper()).post(task)
        return task.get(10, TimeUnit.SECONDS)
    }

    fun jar(profile: String) =
        AndroidCookieJar(
            provider = { if (supported()) cookies(profile) else null },
            configure = { view -> attach(view, profile) },
        )
}
