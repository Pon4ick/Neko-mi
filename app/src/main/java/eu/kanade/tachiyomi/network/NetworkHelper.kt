package eu.kanade.tachiyomi.network

import android.content.Context
import com.google.common.net.HttpHeaders
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.MangaDexLoginHelper
import eu.kanade.tachiyomi.util.lang.isUUID
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.nekomanga.BuildConfig
import org.nekomanga.constants.Constants
import org.nekomanga.constants.MdConstants
import org.nekomanga.core.network.NetworkPreferences
import org.nekomanga.core.network.interceptor.HeadersInterceptor
import org.nekomanga.core.network.interceptor.PriorityRateLimitInterceptor
import org.nekomanga.core.network.interceptor.UserAgentInterceptor
import org.nekomanga.core.network.interceptor.authInterceptor
import org.nekomanga.core.network.interceptor.loggingInterceptor
import org.nekomanga.core.network.interceptor.rateLimit
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.logging.TimberKt
import org.nekomanga.mi.sources.SourceProfiles
import tachiyomi.core.network.AndroidCookieJar as NekoCookies
import tachiyomi.core.network.PREF_DOH_360
import tachiyomi.core.network.PREF_DOH_ADGUARD
import tachiyomi.core.network.PREF_DOH_ALIDNS
import tachiyomi.core.network.PREF_DOH_CLOUDFLARE
import tachiyomi.core.network.PREF_DOH_CONTROLD
import tachiyomi.core.network.PREF_DOH_DNSPOD
import tachiyomi.core.network.PREF_DOH_GOOGLE
import tachiyomi.core.network.PREF_DOH_MULLVAD
import tachiyomi.core.network.PREF_DOH_NJALLA
import tachiyomi.core.network.PREF_DOH_QUAD101
import tachiyomi.core.network.PREF_DOH_QUAD9
import tachiyomi.core.network.PREF_DOH_SHECAN
import tachiyomi.core.network.doh360
import tachiyomi.core.network.dohAdGuard
import tachiyomi.core.network.dohAliDNS
import tachiyomi.core.network.dohCloudflare
import tachiyomi.core.network.dohControlD
import tachiyomi.core.network.dohDNSPod
import tachiyomi.core.network.dohGoogle
import tachiyomi.core.network.dohMullvad
import tachiyomi.core.network.dohNajalla
import tachiyomi.core.network.dohQuad101
import tachiyomi.core.network.dohQuad9
import tachiyomi.core.network.dohShecan
import tachiyomi.core.network.interceptors.CleartextPolicyInterceptor
import tachiyomi.core.network.interceptors.CloudflareInterceptor
import uy.kohesive.injekt.injectLazy

class NetworkHelper private constructor(val context: Context, private val profile: String?) {
    constructor(context: Context) : this(context, null)

    private val scoped by lazy { ConcurrentHashMap<String, NetworkHelper>() }

    internal fun forSource(source: Source): NetworkHelper {
        val name = SourceProfiles.name(source) ?: return this
        return scoped.computeIfAbsent(name) { NetworkHelper(context, it) }
    }

    private val networkPreferences: NetworkPreferences by injectLazy()

    private val mangadexPreferences: MangaDexPreferences by injectLazy()
    private val json: Json by injectLazy()
    private val mangaDexLoginHelper: MangaDexLoginHelper by injectLazy()

    val cacheDir = File(context.cacheDir, "network_cache")

    private val cacheSize = 5L * 1024 * 1024 // 5 MiB

    val cookieManager = profile?.let(SourceProfiles::jar) ?: NekoCookies()
    val cookieJar = AndroidCookieJar(cookieManager)
    val cloudflareClient: OkHttpClient
        get() = extensionClient

    fun defaultUserAgentProvider() = Constants.USER_AGENT

    private val sharedPriorityInterceptor =
        PriorityRateLimitInterceptor(
            permits = 5,
            period = 1,
            unit = TimeUnit.SECONDS,
            prioritySelector = { url ->
                val string = url.toString()
                val isReaderChapter =
                    url.pathSegments.isNotEmpty() &&
                        url.pathSegments[0] == MdConstants.Api.chapter.substringAfterLast("/") &&
                        string.substringAfterLast("/").isUUID()
                val isHomePageOrSearch =
                    url.pathSegments.size == 1 &&
                        url.pathSegments[0] == MdConstants.Api.manga.substringAfterLast("/")

                when {
                    // High Priority (User Actions)
                    isReaderChapter ||
                        isHomePageOrSearch ||
                        url.pathSegments.contains("chapter") ||
                        url.pathSegments.contains("user") ||
                        url.pathSegments.contains("list") ||
                        url.pathSegments.contains("mangadex-seasonal") -> 10

                    // Medium Priority
                    url.host == "uploads.mangadex.org" -> 5

                    // Low Priority (Background Jobs usually fall here)
                    else -> 1
                }
            },
        )

    private fun createDispatcher(): Dispatcher {
        val threadFactory = ThreadFactory { runnable ->
            Thread(runnable, "OkHttp Dispatcher").apply {
                isDaemon = false
                setUncaughtExceptionHandler { thread, throwable ->
                    TimberKt.e(throwable) {
                        "Uncaught exception in OkHttp Dispatcher on ${thread.name}"
                    }
                }
            }
        }
        val executorService =
            ThreadPoolExecutor(
                0,
                Int.MAX_VALUE,
                60,
                TimeUnit.SECONDS,
                SynchronousQueue(),
                threadFactory,
            )
        return Dispatcher(executorService)
    }

    private val baseClientBuilder: OkHttpClient.Builder
        get() {
            val builder =
                OkHttpClient.Builder()
                    .dispatcher(createDispatcher())
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .callTimeout(1, TimeUnit.MINUTES)
                    .cache(if (profile == null) Cache(cacheDir, cacheSize) else null)
                    .cookieJar(cookieManager)
                    .apply {
                        when (networkPreferences.dohProvider().get()) {
                            PREF_DOH_CLOUDFLARE -> dohCloudflare()
                            PREF_DOH_GOOGLE -> dohGoogle()
                            PREF_DOH_ADGUARD -> dohAdGuard()
                            PREF_DOH_QUAD9 -> dohQuad9()
                            PREF_DOH_ALIDNS -> dohAliDNS()
                            PREF_DOH_DNSPOD -> dohDNSPod()
                            PREF_DOH_360 -> doh360()
                            PREF_DOH_QUAD101 -> dohQuad101()
                            PREF_DOH_MULLVAD -> dohMullvad()
                            PREF_DOH_CONTROLD -> dohControlD()
                            PREF_DOH_NJALLA -> dohNajalla()
                            PREF_DOH_SHECAN -> dohShecan()
                        }
                    }
                    .addInterceptor(CleartextPolicyInterceptor())
            return builder
        }

    private fun buildPriorityRateLimitedClient(): OkHttpClient {

        val dispatcher =
            createDispatcher().apply {
                maxRequestsPerHost = 20
                maxRequests = 30
            }
        return baseClientBuilder
            .dispatcher(dispatcher) // Apply the wider dispatcher
            .addInterceptor(sharedPriorityInterceptor) // Use the SINGLE shared instance
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }

    private fun buildAtHomeRateLimitedClient(): OkHttpClient {
        return baseClientBuilder
            .rateLimit(permits = 40, period = 1, unit = TimeUnit.MINUTES)
            .addInterceptor(HeadersInterceptor(MdConstants.baseUrl))
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }

    private fun buildCdnRateLimitedClient(): OkHttpClient {
        return baseClientBuilder
            .rateLimit(20)
            .addInterceptor(HeadersInterceptor(MdConstants.baseUrl))
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }

    private fun buildRateLimitedAuthenticatedClient(): OkHttpClient {
        return buildPriorityRateLimitedClient()
            .newBuilder()
            .addNetworkInterceptor(authInterceptor { mangadexPreferences.sessionToken().get() })
            .authenticator(MangaDexTokenAuthenticator(mangaDexLoginHelper))
            .addInterceptor(HeadersInterceptor(MdConstants.baseUrl))
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }

    private fun buildCloudFlareClient(): OkHttpClient {
        return baseClientBuilder
            .addInterceptor(UserAgentInterceptor())
            .addInterceptor(CloudflareInterceptor(context, cookieManager) { Constants.USER_AGENT })
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }

    val cloudFlareClient by lazy { buildCloudFlareClient() }

    // Installed extensions link to getClient() and inspect the interceptor chain by class name.
    @get:JvmName("getClient")
    val extensionClient by lazy {
        baseClientBuilder
            .addInterceptor(UncaughtExceptionInterceptor())
            .addInterceptor(UserAgentInterceptor())
            .addInterceptor(CloudflareInterceptor(context, cookieManager) { Constants.USER_AGENT })
            .build()
    }

    private class UncaughtExceptionInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response =
            try {
                chain.proceed(chain.request())
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                throw IOException(e)
            }
    }

    @get:JvmName("getNekoClient") val client by lazy { buildPriorityRateLimitedClient() }

    val mangadexClient by lazy {
        client
            .newBuilder()
            .addInterceptor(HeadersInterceptor(MdConstants.baseUrl))
            .addInterceptor(loggingInterceptor({ networkPreferences.verboseLogging().get() }, json))
            .build()
    }
    val cdnClient by lazy { buildCdnRateLimitedClient() }

    val atHomeClient by lazy { buildAtHomeRateLimitedClient() }

    val authClient by lazy { buildRateLimitedAuthenticatedClient() }

    val headers =
        Headers.Builder()
            .apply {
                add(
                    HttpHeaders.USER_AGENT,
                    "Neko ${BuildConfig.VERSION_NAME}" + System.getProperty("http.agent"),
                )
                add(HttpHeaders.REFERER, MdConstants.baseUrl)
                add(HttpHeaders.CONTENT_TYPE, "application/json")
            }
            .build()
}
