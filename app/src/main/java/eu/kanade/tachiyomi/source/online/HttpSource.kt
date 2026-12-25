package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.asObservableSuccess
import eu.kanade.tachiyomi.network.awaitSingle
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.network.services.NetworkServices
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.nekomanga.constants.MdConstants
import org.nekomanga.core.network.GET
import org.nekomanga.domain.chapter.SimpleChapter
import org.nekomanga.mi.sources.SourceLoader
import rx.Observable
import tachiyomi.core.network.interceptors.CleartextPolicyInterceptor
import uy.kohesive.injekt.injectLazy

/** A simple implementation for sources from a website. */
abstract class HttpSource : CatalogueSource {

    /** Network service. */
    private val sharedNetwork: NetworkHelper by injectLazy()
    protected val network: NetworkHelper by lazy {
        if (javaClass.classLoader is SourceLoader) sharedNetwork.forSource(this) else sharedNetwork
    }

    protected val networkServices: NetworkServices by injectLazy()

    //    /**
    //     * Preferences that a source may need.
    //     */
    //    val preferences: SharedPreferences by lazy {
    //        Injekt.get<Application>().getSharedPreferences("source_$id", Context.MODE_PRIVATE)
    //    }

    /** Base url of the website without the trailing slash, like: http://mysite.com */
    open val baseUrl = MdConstants.baseUrl

    override val name = "MangaDex"

    /**
     * Version id used to generate the source id. If the site completely changes and urls are
     * incompatible, you may increase this value and it'll be considered as a new source.
     */
    open val versionId = 1
    override val lang = "en"

    open fun getHomeUrl() = baseUrl

    /**
     * Id of the source. By default it uses a generated id using the first 16 characters (64 bits)
     * of the MD5 of the string: sourcename/language/versionId Note the generated id sets the sign
     * bit to 0.
     */
    override val id by lazy { generateId(name, lang, versionId) }

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and
            Long.MAX_VALUE
    }

    /** Headers used for requests. */
    protected open fun headersBuilder() = Headers.Builder().add("User-Agent", USER_AGENT)

    open val headers: Headers by lazy { headersBuilder().build() }

    /** Default network client for doing requests. */
    open val client: OkHttpClient
        get() = network.extensionClient

    /** Visible name of the source. */
    override fun toString() = name

    private fun <T> parse(request: Request, parser: (Response) -> T): Observable<T> =
        client.newCall(request).asObservableSuccess().map { it.use(parser) }

    override fun fetchPopularManga(page: Int) =
        parse(popularMangaRequest(page), ::popularMangaParse)

    internal fun catalogHealthRequest(): Request = popularMangaRequest(1)

    protected open fun popularMangaRequest(page: Int): Request =
        throw UnsupportedOperationException()

    protected open fun popularMangaParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    override fun fetchLatestUpdates(page: Int) =
        parse(latestUpdatesRequest(page), ::latestUpdatesParse)

    protected open fun latestUpdatesRequest(page: Int): Request =
        throw UnsupportedOperationException()

    protected open fun latestUpdatesParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList) =
        parse(searchMangaRequest(page, query, filters), ::searchMangaParse)

    protected open fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request =
        throw UnsupportedOperationException()

    protected open fun searchMangaParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    override fun fetchMangaDetails(manga: SManga) =
        parse(mangaDetailsRequest(manga)) { mangaDetailsParse(it).apply { initialized = true } }

    protected open fun mangaDetailsParse(response: Response): SManga =
        throw UnsupportedOperationException()

    override fun fetchChapterList(manga: SManga) =
        parse(chapterListRequest(manga), ::chapterListParse)

    protected open fun chapterListRequest(manga: SManga) = GET(baseUrl + manga.url, headers)

    protected open fun chapterListParse(response: Response): List<SChapter> =
        throw UnsupportedOperationException()

    override fun fetchPageList(chapter: SChapter) = parse(pageListRequest(chapter), ::pageListParse)

    protected open fun pageListRequest(chapter: SChapter) = GET(baseUrl + chapter.url, headers)

    protected open fun pageListParse(response: Response): List<Page> =
        throw UnsupportedOperationException()

    open fun fetchImageUrl(page: Page) = parse(imageUrlRequest(page), ::imageUrlParse)

    protected open fun imageUrlRequest(page: Page) = GET(page.url, headers)

    protected open fun imageUrlParse(response: Response): String =
        throw UnsupportedOperationException()

    open suspend fun getImageUrl(page: Page): String = fetchImageUrl(page).awaitSingle()

    open fun getChapterUrl(chapter: SChapter) = pageListRequest(chapter).url.toString()

    open fun prepareNewChapter(chapter: SChapter, manga: SManga) {}

    private val extensionImageClient by lazy {
        client
            .newBuilder()
            .apply {
                // Extensions can render synthetic HTTP URLs locally before the network policy runs.
                val chain = interceptors()
                val policy = chain.filterIsInstance<CleartextPolicyInterceptor>()
                chain.removeAll(policy.toSet())
                chain.addAll(policy)
            }
            .build()
    }

    override suspend fun getImage(page: Page): Response {
        if (page.imageUrl.isNullOrBlank()) page.imageUrl = getImageUrl(page)
        return getImage(page, 0L)
    }

    suspend fun getImage(page: Page, existingSize: Long = 0L): Response =
        extensionImageClient
            .newCachelessCallWithProgress(imageRequest(page), page, existingSize)
            .awaitSuccess()

    open fun getMangaUrl(manga: SManga): String = mangaDetailsRequest(manga).url.toString()

    // used to get the manga url instead of the api manga url
    open fun mangaDetailsRequest(manga: SManga): Request {
        return GET(baseUrl + manga.url, headers)
    }

    protected open suspend fun musicRequest(page: Page): Request =
        GET(requireNotNull(page.musicKey), headers)

    protected open fun imageRequest(page: Page): Request {
        return GET(page.imageUrl!!, headers)
    }

    /**
     * Assigns the url of the chapter without the scheme and domain. It saves some redundancy from
     * database and the urls could still work after a domain change.
     *
     * @param url the full url to the chapter.
     */
    fun SChapter.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    /**
     * Assigns the url of the manga without the scheme and domain. It saves some redundancy from
     * database and the urls could still work after a domain change.
     *
     * @param url the full url to the manga.
     */
    fun SManga.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    /**
     * Returns the url of the given string without the scheme and domain.
     *
     * @param orig the full url.
     */
    private fun getUrlWithoutDomain(orig: String): String {
        return try {
            val uri = URI(orig.replace(" ", "%20"))
            var out = uri.path
            if (uri.query != null) {
                out += "?" + uri.query
            }
            if (uri.fragment != null) {
                out += "#" + uri.fragment
            }
            out
        } catch (e: URISyntaxException) {
            orig
        }
    }

    open fun getChapterUrl(simpleChapter: SimpleChapter): String =
        getChapterUrl(SChapter.create().apply { url = simpleChapter.url })

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:106.0) Gecko/20100101 Firefox/106.0"
    }
}
