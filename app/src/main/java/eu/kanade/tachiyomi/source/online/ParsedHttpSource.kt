// Adapted from https://github.com/mihonapp/mihon (source-api).
// Copyright Tachiyomi and Mihon contributors, Apache-2.0.
package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

abstract class ParsedHttpSource : HttpSource() {
    private fun Document.catalog(selector: String, next: String?, parse: (Element) -> SManga) =
        MangasPage(select(selector).map(parse), next != null && selectFirst(next) != null)

    override fun popularMangaParse(response: Response) =
        response
            .asJsoup()
            .catalog(
                popularMangaSelector(),
                popularMangaNextPageSelector(),
                ::popularMangaFromElement,
            )

    protected abstract fun popularMangaSelector(): String

    protected abstract fun popularMangaNextPageSelector(): String?

    protected abstract fun popularMangaFromElement(element: Element): SManga

    override fun searchMangaParse(response: Response) =
        response
            .asJsoup()
            .catalog(
                searchMangaSelector(),
                searchMangaNextPageSelector(),
                ::searchMangaFromElement,
            )

    protected abstract fun searchMangaSelector(): String

    protected abstract fun searchMangaNextPageSelector(): String?

    protected abstract fun searchMangaFromElement(element: Element): SManga

    override fun latestUpdatesParse(response: Response) =
        response
            .asJsoup()
            .catalog(
                latestUpdatesSelector(),
                latestUpdatesNextPageSelector(),
                ::latestUpdatesFromElement,
            )

    protected abstract fun latestUpdatesSelector(): String

    protected abstract fun latestUpdatesNextPageSelector(): String?

    protected abstract fun latestUpdatesFromElement(element: Element): SManga

    override fun mangaDetailsParse(response: Response) = mangaDetailsParse(response.asJsoup())

    protected abstract fun mangaDetailsParse(document: Document): SManga

    override fun chapterListParse(response: Response) =
        response.asJsoup().select(chapterListSelector()).map(::chapterFromElement)

    protected abstract fun chapterListSelector(): String

    protected abstract fun chapterFromElement(element: Element): SChapter

    override fun pageListParse(response: Response) = pageListParse(response.asJsoup())

    protected abstract fun pageListParse(document: Document): List<Page>

    override fun imageUrlParse(response: Response) = imageUrlParse(response.asJsoup())

    protected abstract fun imageUrlParse(document: Document): String
}
