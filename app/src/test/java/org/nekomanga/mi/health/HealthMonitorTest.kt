package org.nekomanga.mi.health

import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.source.online.HttpSource
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HealthMonitorTest {
    @get:Rule val folder = TemporaryFolder()
    private var stored = "{}"
    private var connected = true
    private val clock = TestTimeSource()
    private val shared = Semaphore(5)

    private fun monitor(limit: Long = 5000) =
        HealthMonitor(
            decodeReadings(stored),
            { stored = Json.encodeToString(it) },
            { connected },
            { it.key != "disabled" },
            { shared },
            { limit },
            clock,
            { 1234L },
        )

    @Test
    fun timingPersistenceAndOffline() = runBlocking {
        val first = monitor()
        first.check(Probe("x") { clock += 999.milliseconds })
        val fresh = monitor()
        assertEquals(Reading(Status.FAST, 1234, 1234, 999), fresh.state.value.readings["x"])
        fresh.check(Probe("x") { clock += 1000.milliseconds })
        assertEquals(Status.SLOW, fresh.state.value.readings["x"]?.status)
        fresh.check(Probe("x") { throw UnknownHostException() })
        assertEquals(Reading(Status.DNS, 1234, 1234, 1000), monitor().state.value.readings["x"])
        val before = stored
        fresh.check(
            Probe("x") {
                connected = false
                throw IOException()
            },
        )
        fresh.bulk(listOf(Probe("other") { throw AssertionError() }))
        assertTrue(fresh.state.value.offline)
        assertEquals(before, stored)
        fresh.clear()
        assertTrue(monitor().state.value.readings.isEmpty())
    }

    @Test
    fun cancellationAndConcurrency() = runBlocking {
        val monitor = monitor()
        val started = CompletableDeferred<Unit>()
        val active = mutableSetOf<String>()
        val probes =
            (1..9).map { n ->
                Probe(n.toString()) {
                    active.add(n.toString())
                    if (active.size == 3) started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        active.remove(n.toString())
                    }
                }
            }
        val job = launch { monitor.bulk(probes + probes) }
        withTimeout(3000) {
            started.await()
            assertEquals(3, active.size)
            assertEquals(Batch(0, 9), monitor.state.value.batch)
            monitor.check(Probe(active.first()) { throw AssertionError() })
            monitor.cancel()
            job.join()
        }
        assertTrue(active.isEmpty())
        assertEquals(HealthState(emptyMap()), monitor.state.value)
        assertEquals(5, shared.availablePermits)
        monitor.bulk(listOf(Probe("disabled") { throw AssertionError() }, Probe("1") {}))
        assertEquals(setOf("1"), monitor.state.value.readings.keys)
    }

    @Test
    fun errorsAndTimeout() = runBlocking {
        assertEquals(Status.TIMEOUT, failure(SocketTimeoutException()).first)
        assertEquals(Status.NETWORK, failure(IOException()).first)
        assertEquals(Status.PARSE, failure(InvalidPage()).first)
        assertEquals(Status.HTTP, failure(IOException(), 503).first)
        assertEquals(Status.LOGIN, failure(IOException(), 401).first)
        assertEquals(Status.VERIFY, failure(Challenge(), 403).first)
        assertEquals(Status.UNMEASURED, failure(NoMeasurement()).first)
        val monitor = monitor(100)
        monitor.check(Probe("a") { awaitCancellation() })
        assertEquals(Status.TIMEOUT, monitor.state.value.readings["a"]?.status)
        monitor.check(Probe("a") { throw IOException("HTTP 429") })
        monitor.check(Probe("a") { throw AssertionError() })
        assertEquals(Status.LIMITED, monitor.state.value.readings["a"]?.status)
    }

    @Test
    fun headersWithoutParsingAndHomeFallback() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val hits = AtomicInteger()
        server.createContext("/") { exchange ->
            hits.incrementAndGet()
            val code =
                when (exchange.requestURI.path) {
                    "/catalog" -> 200
                    "/denied" -> 403
                    else -> if (exchange.requestHeaders.getFirst("X-Test") == "source") 204 else 401
                }
            exchange.sendResponseHeaders(code, -1)
            exchange.close()
        }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.address.port}"
            val http =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        clock += 2000.milliseconds
                        response
                    }
                    .build()
            fun source(path: String?) =
                object : HttpSource() {
                    override val supportsLatest = false
                    override val baseUrl = root
                    override val client = http
                    override val headers = Headers.Builder().add("X-Test", "source").build()

                    override fun popularMangaRequest(page: Int): Request {
                        if (path == null) throw UnsupportedOperationException()
                        return Request.Builder().url(root + path).build()
                    }

                    override fun popularMangaParse(response: Response): Nothing =
                        throw NoSuchMethodError("SManga.setRating")
                }
            val monitor = monitor()
            monitor.check(catalogProbe("api", source("/catalog")))
            monitor.check(catalogProbe("home", source(null)))
            monitor.check(catalogProbe("blocked", source("/denied")))
            val results = decodeReadings(stored)
            assertEquals(ProbeTarget.CATALOG, results["api"]?.target)
            assertEquals(0L, results["api"]?.ms)
            assertEquals(ProbeTarget.WEBSITE, results["home"]?.target)
            assertEquals(204, results["home"]?.http)
            assertEquals(Status.FORBIDDEN, results["blocked"]?.status)
            assertEquals(3, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun freshNetworkDespiteWarmCache() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val hits = AtomicInteger()
        server.createContext("/") { exchange ->
            val count = hits.incrementAndGet()
            if (count > 1) Thread.sleep(60)
            exchange.responseHeaders.add("Cache-Control", "public, max-age=600")
            if (count == 3) exchange.responseHeaders.add("cf-mitigated", "challenge")
            exchange.sendResponseHeaders(if (count == 3) 403 else 200, 1)
            exchange.responseBody.use { it.write(65) }
        }
        server.start()
        try {
            Cache(folder.newFolder(), 1000000).use { cache ->
                val client = OkHttpClient.Builder().cache(cache).build()
                val request =
                    Request.Builder().url("http://127.0.0.1:${server.address.port}/").build()
                fun fetch() = client.newCall(request).execute().use { it.body.string() }
                repeat(2) { fetch() }
                assertEquals(1, hits.get())
                val monitor =
                    HealthMonitor(emptyMap(), {}, { true }, { true }, { shared }, { 5000 })
                val probe =
                    Probe("local") {
                        it.measure(client, request, ProbeTarget.CATALOG)
                    }
                monitor.check(probe)
                assertTrue(monitor.state.value.readings.getValue("local").ms!! >= 55)
                monitor.check(probe)
                assertEquals(Status.VERIFY, monitor.state.value.readings.getValue("local").status)
                assertEquals(3, hits.get())
                assertNull(monitor.state.value.batch)
            }
        } finally {
            server.stop(0)
        }
    }
}
