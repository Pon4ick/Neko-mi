package org.nekomanga.mi.updates

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.R

class PublicReleasesTest {
    private fun entry(code: Int, preview: Boolean = false, draft: Boolean = false): String {
        val tag = "nekomi-$code-1.0.$code"
        return """{"tag_name":"$tag","draft":$draft,"prerelease":$preview,"body":"Notes","id":1,"assets":[{"name":"Neko-mi-universal.apk","state":"uploaded","browser_download_url":"https://github.com/Pon4ick/Neko-mi/releases/download/$tag/Neko-mi-universal.apk"}]}"""
    }

    @Test
    fun `stable scans past previews and drafts`() = runBlocking {
        val first = (3..32).joinToString(",", "[", "]") { entry(it, preview = true) }
        suspend fun check(channel: String) =
            selectUpdate(PublicReleases.origin, channel, 1) { url ->
                assertEquals("api.github.com", url.host)
                assertEquals("/repos/Pon4ick/Neko-mi/releases", url.encodedPath)
                if (url.queryParameter("page") == "1") first
                else "[${entry(33,draft=true)},${entry(2)}]"
            }
        val stable = requireNotNull(check(STABLE))
        assertEquals(2, stable.code)
        assertEquals(
            "https://github.com/Pon4ick/Neko-mi/releases/tag/nekomi-2-1.0.2",
            stable.releaseLink,
        )
        assertEquals(PublicReleases.page(stable.code, stable.version), stable.releaseLink)
        assertEquals(32, check(PREVIEW)?.code)
        assertEquals(
            31,
            selectUpdate(PublicReleases.origin, PREVIEW, 1) { "[${entry(31,true)},${entry(12)}]" }
                ?.code,
        )
    }

    @Test
    fun `rejects other repositories malformed tags and incomplete assets`() = runBlocking {
        for (invalid in
            listOf(
                entry(2).replace("Pon4ick/Neko-mi", "nekomangaorg/Neko"),
                entry(2).replace("nekomi-2-", "nekomi-x-"),
                entry(2).replace("uploaded", "starter"),
            )) {
            try {
                selectUpdate(PublicReleases.origin, STABLE, 1) { "[$invalid]" }
                error("Accepted invalid metadata")
            } catch (failure: UpdateFailure) {
                assertEquals(R.string.mi_updates_invalid, failure.messageId)
            }
        }
    }

    @Test
    fun `redirect only permits the GitHub release asset host`() {
        val url =
            "https://release-assets.githubusercontent.com/github-production-release-asset/1/file"
        assertTrue(PublicReleases.allowedAsset(url.toHttpUrl()))
        for (invalid in
            listOf(
                url.replace("https:", "http:"),
                url.replace(".com/", ".com.example/"),
                url.replace(".com/", ".com:444/"),
                url.replace("//", "//user@"),
                url.replace("github-production-release-asset", "other"),
            )) {
            assertFalse(PublicReleases.allowedAsset(invalid.toHttpUrl()))
        }
    }
}
