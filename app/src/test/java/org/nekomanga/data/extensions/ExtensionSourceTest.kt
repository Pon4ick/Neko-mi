package org.nekomanga.data.extensions

import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rx.Observable

class ExtensionSourceTest {
    private class LegacySource : HttpSource() {
        override val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(if (request.url.encodedPath == "/1") 200 else 429)
                        .message("fixture")
                        .body("Title".toResponseBody())
                        .build()
                }
                .build()

        override fun popularMangaRequest(page: Int) =
            Request.Builder().url("https://example.org/$page").build()

        override fun popularMangaParse(response: Response) =
            MangasPage(
                listOf(
                    SManga.create().apply {
                        title = response.body.string()
                        url = "/title"
                    },
                ),
                true,
            )

        var cancelled = false

        override fun fetchLatestUpdates(page: Int): Observable<MangasPage> =
            Observable.never<MangasPage>().doOnUnsubscribe { cancelled = true }
    }

    @Test
    fun legacyParserReceivesOnlySuccessfulResponses() = runBlocking {
        val source = LegacySource()
        assertEquals("Title", source.getPopularManga(1).mangas.single().title)
        try {
            source.getPopularManga(2)
            throw AssertionError("Expected an HTTP error")
        } catch (e: HttpException) {
            assertEquals(429, e.code)
        }
    }

    @Test
    fun cancellationUnsubscribesLegacyStream() = runBlocking {
        val source = LegacySource()
        launch(start = CoroutineStart.UNDISPATCHED) { source.getLatestUpdates(1) }.cancelAndJoin()
        assertTrue(source.cancelled)
    }
}
