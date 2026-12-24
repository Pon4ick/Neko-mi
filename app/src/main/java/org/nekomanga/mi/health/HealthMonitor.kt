package org.nekomanga.mi.health

import eu.kanade.tachiyomi.network.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.nekomanga.data.extensions.ExtensionIdentity

@Serializable
internal enum class Status {
    FAST,
    SLOW,
    VERY_SLOW,
    FORBIDDEN,
    TIMEOUT,
    DNS,
    NETWORK,
    HTTP,
    PARSE,
    LIMITED,
    LOGIN,
    VERIFY,
    UNSUPPORTED,
    FAILED,
    UNMEASURED;

    val available
        get() = this == FAST || this == SLOW || this == VERY_SLOW

    val interaction
        get() = this == LOGIN || this == VERIFY
}

@Serializable
internal data class Reading(
    @SerialName("status") val status: Status,
    @SerialName("checked") val checked: Long,
    @SerialName("success") val success: Long? = null,
    @SerialName("ms") val ms: Long? = null,
    @SerialName("http") val http: Int? = null,
    @SerialName("retry") val retry: Long = 0,
    @SerialName("target") val target: ProbeTarget? = null,
)

internal class Challenge : IOException()

internal class InvalidPage : IOException()

internal class NoMeasurement : IOException()

private val httpPattern = Regex("(?i)HTTP(?: error)?[ :]+([1-5][0-9]{2})\\b")

internal fun failure(error: Throwable, response: Int? = null): Pair<Status, Int?> {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    causes.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
    val code =
        causes.filterIsInstance<HttpException>().firstOrNull()?.code
            ?: response?.takeIf { it >= 400 }
            ?: causes.firstNotNullOfOrNull {
                httpPattern.find(it.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            }
    val text = causes.joinToString { it.javaClass.simpleName + " " + it.message }.lowercase()
    val status =
        when {
            code == 429 || "rate limit" in text || "too many requests" in text -> Status.LIMITED
            causes.any { it is Challenge } ||
                "cloudflare" in text ||
                "captcha" in text ||
                "verification required" in text -> Status.VERIFY
            code == 401 ||
                "login required" in text ||
                "log in" in text ||
                "authentication required" in text ||
                "sign in" in text -> Status.LOGIN
            code == 403 -> Status.FORBIDDEN
            code != null -> Status.HTTP
            causes.any { it is UnknownHostException } -> Status.DNS
            causes.any { it is InterruptedIOException } || "timed out" in text -> Status.TIMEOUT
            error is NoMeasurement -> Status.UNMEASURED
            causes.any {
                it is UnsupportedOperationException ||
                    it is LinkageError ||
                    it is NotImplementedError
            } -> Status.UNSUPPORTED
            causes.any {
                it is InvalidPage ||
                    it is SerializationException ||
                    it is IllegalArgumentException ||
                    it is NoSuchElementException ||
                    it is IndexOutOfBoundsException
            } || "parse" in text || "json" in text -> Status.PARSE
            causes.any { it is IOException } -> Status.NETWORK
            else -> Status.FAILED
        }
    return status to code
}

internal data class Probe(
    val key: String,
    val entry: ExtensionIdentity? = null,
    val execute: suspend (ProbeTraffic) -> Unit,
)

internal data class Batch(val done: Int, val total: Int)

internal data class HealthState(
    val readings: Map<String, Reading>,
    val running: Set<String> = emptySet(),
    val batch: Batch? = null,
    val offline: Boolean = false,
)

internal class HealthMonitor(
    initial: Map<String, Reading>,
    private val save: (Map<String, Reading>) -> Unit,
    private val online: () -> Boolean,
    private val enabled: (Probe) -> Boolean,
    private val permits: () -> Semaphore,
    private val timeout: () -> Long,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(HealthState(initial))
    val state = mutable.asStateFlow()
    private val pool = Semaphore(3)
    private val reserved = mutableSetOf<String>()
    private var batchJob: Job? = null

    @Synchronized
    fun clear() {
        if (reserved.isNotEmpty() || batchJob != null) return
        save(emptyMap())
        mutable.value = HealthState(emptyMap())
    }

    @Synchronized
    fun cancel() {
        batchJob?.cancel()
    }

    suspend fun bulk(probes: List<Probe>) = coroutineScope {
        val job = currentCoroutineContext()[Job]!!
        val targets = probes.distinctBy { it.key }.filter { enabled(it) }
        synchronized(this@HealthMonitor) {
            if (batchJob != null) return@coroutineScope
            batchJob = job
            mutable.update { it.copy(batch = Batch(0, targets.size)) }
        }
        try {
            coroutineScope {
                targets.forEach { probe ->
                    launch {
                        check(probe)
                        mutable.update { it.copy(batch = Batch(it.batch!!.done + 1, targets.size)) }
                    }
                }
            }
        } finally {
            synchronized(this@HealthMonitor) {
                batchJob = null
                mutable.update { it.copy(batch = null) }
            }
        }
    }

    suspend fun check(probe: Probe) {
        val key = probe.key
        synchronized(this) { if (!reserved.add(key)) return }
        try {
            pool.withPermit {
                permits().withPermit {
                    if (!enabled(probe)) return
                    val previous = state.value.readings[key]
                    if ((previous?.retry ?: 0) > now()) return
                    if (!online()) {
                        mutable.update { it.copy(offline = true) }
                        return
                    }
                    mutable.update { it.copy(running = it.running + key, offline = false) }
                    val traffic = ProbeTraffic(clock)
                    val limit = timeout()
                    val start = clock.markNow()
                    val error =
                        try {
                            val completed =
                                withTimeoutOrNull(limit) {
                                    probe.execute(traffic)
                                    true
                                }
                            if (
                                completed == null || start.elapsedNow().inWholeMilliseconds >= limit
                            )
                                InterruptedIOException()
                            else null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        } catch (e: LinkageError) {
                            e
                        } catch (e: NotImplementedError) {
                            e
                        }
                    val ms = traffic.ms ?: start.elapsedNow().inWholeMilliseconds
                    currentCoroutineContext().ensureActive()
                    if (!online()) {
                        mutable.update { it.copy(offline = true) }
                        return
                    }
                    val time = now()
                    val reading =
                        if (error == null)
                            Reading(
                                when {
                                    ms < 1000 -> Status.FAST
                                    ms < 5000 -> Status.SLOW
                                    else -> Status.VERY_SLOW
                                },
                                time,
                                time,
                                ms,
                                http = traffic.code,
                                target = traffic.target,
                            )
                        else {
                            val (status, code) = failure(error, traffic.code)
                            val retry =
                                if (status == Status.LIMITED) maxOf(time + 60000, traffic.retry)
                                else traffic.retry
                            Reading(
                                status,
                                time,
                                previous?.success,
                                previous?.ms,
                                code,
                                retry,
                                traffic.target,
                            )
                        }
                    synchronized(this) {
                        val updated = state.value.readings + (key to reading)
                        save(updated)
                        mutable.update { it.copy(readings = updated) }
                    }
                }
            }
        } finally {
            synchronized(this) {
                reserved.remove(key)
                mutable.update { it.copy(running = it.running - key) }
            }
        }
    }
}
