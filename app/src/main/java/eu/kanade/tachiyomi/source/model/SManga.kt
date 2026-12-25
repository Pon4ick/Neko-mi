package eu.kanade.tachiyomi.source.model

import eu.kanade.tachiyomi.data.database.models.MangaImpl
import eu.kanade.tachiyomi.source.online.utils.FollowStatus
import eu.kanade.tachiyomi.source.online.utils.MdUtil
import java.io.Serializable
import kotlinx.serialization.json.JsonObject
import org.nekomanga.constants.Constants.ALT_TITLES_SEPARATOR
import tachiyomi.source.model.MangaInfo

interface SManga : Serializable {
    enum class Tracker {
        AniList,
        Bangumi,
        Comick,
        Hikka,
        Kitsu,
        MangaBaka,
        MangaUpdates,
        MyAnimeList,
        Shikimori,
        AnimePlanet,
        NovelUpdates,
    }

    enum class ContentRating {
        Everyone,
        Teen,
        Mature,
        Adults,
    }

    enum class ReadingMode {
        RightToLeft,
        LeftToRight,
        LongStrip,
    }

    class Rating(val score: Int, val votes: Int? = null) : Serializable

    class ExternalLink(val label: String, val url: String, val language: String? = null) :
        Serializable

    class ExtraInfo(val label: String, val value: String) : Serializable

    data class Stats(
        val views: Long? = null,
        val likes: Long? = null,
        val followers: Long? = null,
    ) : Serializable

    var language: String?
    var originalLanguage: String?
    var externalLinks: List<ExternalLink>
    var extraInfo: List<ExtraInfo>
    var stats: Stats

    // Extensions link to these exact JVM descriptors. Neko stores a separate ten-point string.
    fun getRating(): Rating?

    fun setRating(value: Rating?)

    fun getAltTitles(): List<String>

    var banner: String?
    var contentRating: ContentRating?
    var readingMode: ReadingMode?
    var trackers: Map<Tracker, String>
    var update_strategy: UpdateStrategy
    var memo: JsonObject
    var genres: List<String>
        get() = genre?.split(", ").orEmpty()
        set(value) {
            genre = value.joinToString(", ")
        }

    var url: String

    var title: String

    var artist: String?

    var author: String?

    var description: String?

    var genre: String?

    var status: Int

    var thumbnail_url: String?

    var initialized: Boolean

    var follow_status: FollowStatus?

    var lang_flag: String?

    var anilist_id: String?

    var my_anime_list_id: String?

    var kitsu_id: String?

    var manga_updates_id: String?

    var anime_planet_id: String?

    var other_urls: String?

    var missing_chapters: String?

    var rating: String?

    var users: String?

    var replies_count: String?

    var thread_id: String?

    var merge_manga_url: String?

    var merge_manga_image_url: String?

    var last_volume_number: Int?

    var last_chapter_number: Int?

    var alt_titles: String?

    fun setAltTitles(altTitles: List<String>?) {
        alt_titles = altTitles?.joinToString(ALT_TITLES_SEPARATOR)
    }

    // Extension snapshots must not run the database merge rules in MangaImpl.copyFrom.
    fun copy(): SManga =
        create().also {
            it.url = url
            it.title = title
            it.setAltTitles(getAltTitles())
            it.artist = artist
            it.author = author
            it.description = description
            it.genres = genres
            it.status = status
            it.thumbnail_url = thumbnail_url
            it.banner = banner
            it.language = language
            it.originalLanguage = originalLanguage
            it.contentRating = contentRating
            it.setRating(getRating())
            if (getRating() == null) it.rating = rating
            it.externalLinks = externalLinks
            it.extraInfo = extraInfo
            it.trackers = trackers
            it.stats = stats
            it.readingMode = readingMode
            it.update_strategy = update_strategy
            it.initialized = initialized
            it.memo = memo
        }

    fun copyFrom(other: SManga) {
        if (other.author != null) {
            author = other.author
        }

        if (other.artist != null) {
            artist = other.artist
        }

        if (other.description != null) {
            description = other.description
        }

        if (other.genre != null) {
            genre = other.genre
        }

        if (other.thumbnail_url != null) {
            thumbnail_url = other.thumbnail_url
        }

        if (other.lang_flag != null) {
            lang_flag = other.lang_flag
        }

        if (other.follow_status != null) {
            follow_status = other.follow_status
        }

        if (other.anilist_id != null) {
            anilist_id = other.anilist_id
        }
        if (other.kitsu_id != null) {
            kitsu_id = other.kitsu_id
        }

        if (other.my_anime_list_id != null) {
            my_anime_list_id = other.my_anime_list_id
        }

        if (other.anime_planet_id != null) {
            anime_planet_id = other.anime_planet_id
        }

        if (other.manga_updates_id != null) {
            manga_updates_id = other.manga_updates_id
        }

        if (other.other_urls != null) {
            other_urls = other.other_urls
        }

        if (other.alt_titles != null) {
            alt_titles = other.alt_titles
        }

        last_volume_number = other.last_volume_number

        last_chapter_number = other.last_chapter_number

        missing_chapters = other.missing_chapters

        status = other.status

        val sourceRating = other.getRating()
        if (sourceRating != null) setRating(sourceRating) else rating = other.rating
        users = other.users
        thread_id = other.thread_id
        replies_count = other.replies_count

        if (!initialized) {
            initialized = other.initialized
        }
    }

    companion object {
        const val UNKNOWN = 0
        const val ONGOING = 1
        const val COMPLETED = 2
        const val LICENSED = 3
        const val PUBLICATION_COMPLETE = 4
        const val CANCELLED = 5
        const val HIATUS = 6
        const val PUBLISHING_FINISHED = PUBLICATION_COMPLETE
        const val ON_HIATUS = HIATUS
        const val DROPPED = 7
        const val UPCOMING = 8

        fun create(): SManga {
            return MangaImpl().apply { title = "" }
        }
    }
}

fun SManga.toMangaInfo(): MangaInfo {
    return MangaInfo(
        key = this.url,
        title = this.title,
        artist = this.artist ?: "",
        author = this.author ?: "",
        description = this.description ?: "",
        genres = this.genre?.split(", ") ?: emptyList(),
        status = this.status,
        cover = this.thumbnail_url ?: "",
    )
}

fun MangaInfo.toSManga(): SManga {
    val mangaInfo = this
    return SManga.create().apply {
        url = mangaInfo.key
        title = mangaInfo.title
        artist = mangaInfo.artist
        author = mangaInfo.author
        description = mangaInfo.description
        genre = mangaInfo.genres.joinToString(", ")
        status = mangaInfo.status
        thumbnail_url = mangaInfo.cover
    }
}

fun SManga.uuid(): String {
    return MdUtil.getMangaUUID(this.url)
}
