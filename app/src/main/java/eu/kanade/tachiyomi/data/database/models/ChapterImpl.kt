package eu.kanade.tachiyomi.data.database.models

import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.serialization.json.JsonObject

class ChapterImpl : Chapter {
    override var thumbnail: SChapter.Thumbnail? = null
    override var contentAccess: SChapter.ContentAccess = SChapter.ContentAccess.Open
    override var stats = SChapter.Stats()
    override var note: String? = null
    override var hasMusic = false
    override var memo = JsonObject(emptyMap())

    override var id: Long? = null

    override var manga_id: Long? = null

    override lateinit var url: String

    override lateinit var name: String

    override var vol: String = ""

    override var chapter_txt: String = ""

    override var chapter_title: String = ""

    override var scanlator: String? = null

    override var uploader: String? = null

    override var read: Boolean = false

    override var bookmark: Boolean = false

    override var last_page_read: Int = 0

    override var pages_left: Int = 0

    override var date_fetch: Long = 0

    override var date_upload: Long = 0

    override var chapter_number: Float = 0f

    override var source_order: Int = 0

    override var smart_order: Int = 0

    override var language: String? = null

    override var isUnavailable: Boolean = false

    override var mangadex_chapter_id: String = ""

    override var old_mangadex_id: String? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false

        val chapter = other as ChapterImpl
        if (mangadex_chapter_id.isNotEmpty() || chapter.mangadex_chapter_id.isNotEmpty()) {
            return mangadex_chapter_id == chapter.mangadex_chapter_id
        }
        return manga_id != null &&
            manga_id == chapter.manga_id &&
            ::url.isInitialized &&
            chapter::url.isInitialized &&
            url == chapter.url
    }

    override fun hashCode(): Int {
        if (mangadex_chapter_id.isNotEmpty()) return mangadex_chapter_id.hashCode()
        return 31 * manga_id.hashCode() + if (::url.isInitialized) url.hashCode() else 0
    }
}
