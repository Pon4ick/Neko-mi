package org.nekomanga.mi.updates

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.R

class UpdatePolicyTest {
    private val feed = "https://updates.invalid/index".toHttpUrl()
    private val stable =
        MiRelease(
            PACKAGE,
            STABLE,
            10,
            "1.10",
            "notes",
            "https://updates.invalid/app.apk",
            "https://updates.invalid/notes",
        )
    private val preview = stable.copy(code = 11, channel = PREVIEW, version = "1.11-beta")

    @Test
    fun `channel switches never roll back and preview can graduate`() = runBlocking {
        val data = Json.encodeToString(listOf(preview, stable))
        assertEquals(stable, selectUpdate(feed, STABLE, 9) { data })
        assertEquals(preview, selectUpdate(feed, PREVIEW, 10) { data })
        assertNull(selectUpdate(feed, STABLE, 11) { data })
        assertNull(selectUpdate(feed, STABLE, 10) { data })
        val next = stable.copy(code = 12, version = "1.11")
        assertEquals(
            next,
            selectUpdate(feed, PREVIEW, 11) { Json.encodeToString(listOf(next, preview)) },
        )
    }

    @Test
    fun `invalid feeds fail separately from an empty channel or offline device`() = runBlocking {
        assertNull(selectUpdate(feed, STABLE, 1) { "[]" })
        for (bad in
            listOf(
                "",
                "[{}]",
                "{",
                Json.encodeToString(listOf(stable, stable)),
                Json.encodeToString(
                    listOf(stable.copy(downloadLink = "https://other.invalid/app.apk")),
                ),
                Json.encodeToString(listOf(stable.copy(packageId = "other"))),
            )) {
            assertEquals(
                R.string.mi_updates_invalid,
                failure { selectUpdate(feed, STABLE, 1) { bad } },
            )
        }
        assertEquals(
            R.string.mi_updates_network,
            failure { selectUpdate(feed, STABLE, 1) { throw IOException() } },
        )
        assertEquals(
            R.string.mi_updates_unconfigured,
            failure { selectUpdate(null, STABLE, 1) { error("No request expected") } },
        )
    }

    private suspend fun failure(check: suspend () -> Unit): Int =
        try {
            check()
            error("Expected a rejected release")
        } catch (failure: UpdateFailure) {
            failure.messageId
        }

    @Test
    fun `only an exact signed in-place upgrade qualifies`() {
        val current = UpdateIdentity(PACKAGE, 9, "1.9", setOf("a"))
        val apk = current.copy(code = 10, name = stable.version)
        assertTrue(stable.accepts(current, apk))
        assertFalse(stable.accepts(current.copy(id = "$PACKAGE.debug"), apk))
        assertFalse(stable.accepts(apk, apk))
        assertFalse(stable.accepts(current.copy(code = 11), apk))
        for (bad in
            listOf(
                apk.copy(id = "org.nekomanga.neko"),
                apk.copy(code = 12),
                apk.copy(name = null),
                apk.copy(signers = setOf("b")),
                apk.copy(signers = emptySet()),
            )) assertFalse(stable.accepts(current, bad))
    }
}
