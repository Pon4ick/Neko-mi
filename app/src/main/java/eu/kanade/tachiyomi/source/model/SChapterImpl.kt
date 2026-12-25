package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import org.nekomanga.mi.compatibility.legacyChapterNumber
import org.nekomanga.mi.compatibility.sourceChapterNumber

class SChapterImpl : SChapter {
    override var thumbnail: SChapter.Thumbnail? = null
    override var contentAccess: SChapter.ContentAccess = SChapter.ContentAccess.Open
    override var stats = SChapter.Stats()
    override var note: String? = null
    override var hasMusic = false
    override var memo = JsonObject(emptyMap())

    override lateinit var url: String

    override var name: String = ""

    override var vol: String = ""

    override var chapter_txt: String = ""

    override var chapter_title: String = ""

    override var date_upload: Long = 0

    override var volume: String? = "nan"
    private var sourceNumber: String? = "nan"
    override var number: String?
        get() = sourceNumber
        set(value) {
            chapter_number = legacyChapterNumber(value)
            sourceNumber = value
        }

    // Keep the original float for built-in sources; only the extension string is rounded.
    override var chapter_number: Float = -1f
        set(value) {
            field = value
            sourceNumber = sourceChapterNumber(value)
        }

    override var scanlators: List<String> = emptyList()
    override var scanlator: String?
        get() = scanlators.joinToString().ifEmpty { null }
        set(value) {
            scanlators = listOfNotNull(value?.trim()?.ifEmpty { null })
        }

    override fun copyFrom(other: SChapter) {
        if (other === this) return
        super.copyFrom(other)
        if (other is SChapterImpl) {
            sourceNumber = other.sourceNumber
            volume = other.volume
            scanlators = other.scanlators
        }
    }

    override var uploader: String? = null

    override var language: String? = null

    override var isUnavailable: Boolean = false

    override var mangadex_chapter_id: String = ""

    override var old_mangadex_id: String? = null
}
