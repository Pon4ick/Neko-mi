package org.nekomanga.data.extensions

import eu.kanade.tachiyomi.network.HttpException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.nekomanga.R

class SourceErrorTest {
    @Test
    fun onlySuggestsWebLoginForAnExplicitHintOnMissingContent() {
        val error = IOException("HTTP 404. Для авторизации на сайте используйте WebView.")
        assertEquals(
            R.string.mi_source_web_login,
            SourceUpdateFailure(error.sourceError()).sourceErrorRes(),
        )
        assertEquals(R.string.mi_source_error, HttpException(404).sourceErrorRes())
    }

    @Test
    fun detectsWrappedAndLocalizedSignInRequests() {
        for (error in
            listOf(
                HttpException(401),
                IOException("Для чтения требуется авторизация"),
                IOException("Please log in to continue"),
                IOException("HTTP error 401"),
            )) {
            assertEquals(R.string.mi_source_sign_in, RuntimeException(error).sourceErrorRes())
        }
    }

    @Test
    fun requiresAnExplicitChallengeBeforeOfferingWebViewForCloudflare() {
        assertEquals(
            R.string.mi_source_challenge,
            IOException("Cloudflare challenge failed", HttpException(403)).sourceErrorRes(),
        )
        assertEquals(
            R.string.mi_source_restricted,
            IOException("HTTP 403 from Cloudflare").sourceErrorRes(),
        )
    }

    @Test
    fun distinguishesRestrictionsFromNetworkErrors() {
        assertEquals(R.string.mi_source_restricted, HttpException(403).sourceErrorRes())
        assertEquals(
            R.string.mi_source_restricted,
            IOException("HTTP 403 Forbidden").sourceErrorRes(),
        )
        assertEquals(
            R.string.mi_source_error,
            IOException("Timeout loading chapter 401").sourceErrorRes(),
        )
        assertEquals(R.string.mi_source_error, HttpException(503).sourceErrorRes())
    }
}
