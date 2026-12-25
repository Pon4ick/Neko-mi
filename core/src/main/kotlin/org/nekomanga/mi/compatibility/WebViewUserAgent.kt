// Adapted for Neko-mi from Mihon's WebViewUtil.kt at f0c8ccac1.
// Copyright Tachiyomi and Mihon contributors, Apache-2.0.
package org.nekomanga.mi.compatibility

import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import org.nekomanga.logging.TimberKt

private val chromeVersion = Regex("""Chrome/(\d+)(\.[\d.]+)?""")

fun WebView.setSourceUserAgent(agent: String) {
    settings.userAgentString = agent
    val match = chromeVersion.find(agent) ?: return
    val major = match.groupValues[1].toIntOrNull() ?: return
    try {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val original = WebSettingsCompat.getUserAgentMetadata(settings)
        val full =
            original.fullVersion?.takeIf { it.substringBefore('.') == major.toString() }
                ?: "$major" + match.groupValues[2].ifEmpty { ".0.0.0" }
        val builder = UserAgentMetadata.Builder(original).withSourceDevice(agent)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) {
            val factor =
                if ("Mobile" in agent) UserAgentMetadata.FORM_FACTOR_MOBILE
                else UserAgentMetadata.FORM_FACTOR_DESKTOP
            builder.setFormFactors(listOf(factor))
        }
        WebSettingsCompat.setUserAgentMetadata(
            settings,
            builder.setFullVersion(full).setBrandVersionList(sourceBrands(major, full)).build(),
        )
    } catch (e: Exception) {
        TimberKt.e(e) { "Failed to update WebView user agent metadata" }
    }
}

fun UserAgentMetadata.Builder.withSourceDevice(agent: String): UserAgentMetadata.Builder {
    setMobile("Mobile" in agent)
    when {
        "Windows" in agent ->
            setPlatform("Windows").setPlatformVersion("19.0.0").setArchitecture("x86")
        "Macintosh" in agent ->
            setPlatform("macOS").setPlatformVersion("15.5.0").setArchitecture("arm")
        "X11; Linux" in agent ->
            setPlatform("Linux")
                .setPlatformVersion("")
                .setArchitecture(if ("aarch64" in agent) "arm" else "x86")
        else -> return this
    }
    return setModel("").setBitness(64)
}

// Chromium's GenerateBrandVersionList uses the major version for both GREASE and order.
fun sourceBrands(major: Int, full: String): List<UserAgentMetadata.BrandVersion> {
    val chars = " (:-./);=?_"
    val first = major % chars.length
    val grease = "Not${chars[first]}A${chars[(first + 1) % chars.length]}Brand"
    val version = listOf("8", "99", "24")[major % 3]
    fun brand(name: String, short: String, exact: String) =
        UserAgentMetadata.BrandVersion.Builder()
            .setBrand(name)
            .setMajorVersion(short)
            .setFullVersion(exact)
            .build()
    val brands =
        listOf(
            brand(grease, version, "$version.0.0.0"),
            brand("Chromium", "$major", full),
            brand("Google Chrome", "$major", full),
        )
    val order = listOf("012", "021", "102", "201", "120", "210")[major % 6]
    return order.map { brands[it - '0'] }
}
