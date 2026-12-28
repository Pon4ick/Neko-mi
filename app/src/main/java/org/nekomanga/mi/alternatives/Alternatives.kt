package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.model.MangaTag
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.utils.MdUtil
import eu.kanade.tachiyomi.util.chapter.ChapterRecognition
import kotlinx.serialization.json.JsonPrimitive
import org.nekomanga.constants.MdConstants
import org.nekomanga.domain.manga.Artwork
import org.nekomanga.mi.health.Reading

internal data class AlternativeSettings(
    val automatic: Boolean = true,
    val languages: Set<String> = emptySet(),
    val sources: Set<String> = emptySet(),
    val series: Boolean = true,
    val relations: Set<Relation> = defaultRelations,
    val allSeriesSources: Boolean = true,
    val dexAliases: Boolean = true,
    val showAlternatives: Boolean = true,
    val seriesAutomatic: Boolean = automatic,
    val seriesLanguages: Set<String> = languages,
    val seriesSources: Set<String> = sources,
) {
    val autoSearch
        get() = (showAlternatives && automatic) || (series && seriesAutomatic)

    fun searchScope(force: Boolean) =
        if (force || !autoSearch) this
        else
            copy(
                showAlternatives = showAlternatives && automatic,
                series = series && seriesAutomatic,
            )

    fun alternativesFor(info: AlternativeSource) =
        showAlternatives && info.selected(sources, languages)

    fun partsFor(info: AlternativeSource, owner: String?) =
        series &&
            (allSeriesSources || owner == info.key) &&
            info.selected(seriesSources, seriesLanguages)

    fun queryLanguages(info: AlternativeSource, owner: String?): Set<String> {
        val alternatives = alternativesFor(info)
        val parts = partsFor(info, owner)
        return info.languages.filterTo(linkedSetOf()) { code ->
            (alternatives && (languages.isEmpty() || code in languages)) ||
                (parts && (seriesLanguages.isEmpty() || code in seriesLanguages))
        }
    }

    private fun AlternativeSource.selected(keys: Set<String>, codes: Set<String>) =
        (keys.isEmpty() || key in keys) && (codes.isEmpty() || languages.any { it in codes })
}

internal data class AlternativeSource(
    val key: String,
    val name: String,
    val languages: Set<String>,
    val packageName: String?,
)

internal data class ChapterSummary(
    val count: Int,
    val latest: Float?,
    val updatedAt: Long?,
    val ahead: Int = 0,
)

internal data class Alternative(
    val key: String,
    val source: AlternativeSource,
    val title: String,
    val artwork: Artwork,
    val score: Int,
    val chapters: ChapterSummary? = null,
    val health: Reading? = null,
    val comparing: Boolean = false,
    val comparisonFailed: Boolean = false,
    val stale: Boolean = false,
    val confirmedLanguages: Set<String> = emptySet(),
    val sameProvider: Boolean = false,
    val part: SeriesPart? = null,
) {
    val confident
        get() = score >= 90
}

internal data class AlternativesState(
    val settings: AlternativeSettings = AlternativeSettings(),
    val sources: List<AlternativeSource> = emptyList(),
    val currentName: String = "",
    val current: ChapterSummary? = null,
    val results: List<Alternative> = emptyList(),
    val parts: List<Alternative> = emptyList(),
    val loading: Boolean = true,
    val searched: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val error: Boolean = false,
    val manualRefresh: Boolean = false,
) {
    val searching: Boolean
        get() = loading && total > 0 && done < total
}

internal fun SManga.matchMetadata(dex: Boolean = false): MatchMetadata {
    // Third-party SManga implementations need not implement the extra Neko properties.
    val host = this as? Manga
    fun field(key: String) = (host?.memo?.get(key) as? JsonPrimitive)?.content
    val formats = setOf("manga", "manhwa", "manhua", "novel", "light novel", "web novel")
    val tags = genre?.split(',')?.map { it.trim().lowercase() }.orEmpty()
    return MatchMetadata(
        titles =
            (listOf(title) +
                    host?.getAltTitles().orEmpty() +
                    if (dex) emptyList() else extensionAliases())
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinctBy { it.lowercase() },
        authors = author,
        artists = artist,
        year = (field("year") ?: field("publicationYear"))?.toIntOrNull(),
        language = host?.lang_flag ?: field("originalLanguage"),
        format = field("format") ?: tags.firstOrNull { it in formats },
        fullColor = MangaTag.FULL_COLOR.prettyPrint.lowercase() in tags,
        identifiers =
            buildMap {
                host?.trackers?.forEach { (tracker, value) -> put(tracker.name, value) }
                host?.anilist_id?.let { put("AniList", it) }
                host?.my_anime_list_id?.let { put("MyAnimeList", it) }
                host?.kitsu_id?.let { put("Kitsu", it) }
                host?.manga_updates_id?.let { put("MangaUpdates", it) }
                if (dex) put("md", MdUtil.getMangaUUID(url))
                else field("mangadex")?.let { put("md", it) }
            },
    )
}

internal fun MatchMetadata.queries(languages: Set<String>): List<String> {
    fun script(title: String) =
        when {
            title.any { it in '\u0400'..'\u052f' } -> "ru"
            title.any { it in '\u3040'..'\u30ff' } -> "ja"
            title.any { it in '\uac00'..'\ud7af' } -> "ko"
            title.any { it in '\u3400'..'\u9fff' } -> "zh"
            else -> "en"
        }
    val usable = titles.filter { it.isNotBlank() && it.length <= 256 }
    val preferred = usable.drop(1).sortedByDescending { script(it) in languages }
    val ordered = (usable.take(1) + preferred).sortedByDescending { script(it) in languages }
    return (ordered.distinctBy(::script) + ordered).distinct().take(3)
}

internal data class Releases(
    val count: Int,
    val numbers: List<Float>,
    val updatedAt: Long?,
    val languages: Set<String> = emptySet(),
) {
    fun summary(current: Float? = null) =
        ChapterSummary(
            count,
            numbers.maxOrNull(),
            updatedAt,
            if (current == null) 0 else numbers.count { it > current },
        )
}

internal fun List<SChapter>.releases(
    languages: Set<String> = emptySet(),
    dex: Boolean = false,
    manga: SManga? = null,
): Releases {
    val rows = filter {
        it.url.isNotBlank() &&
            !it.isUnavailable &&
            it.scanlator !in MdConstants.UnsupportedOfficialGroupList &&
            (languages.isEmpty() || it.language in languages)
    }
        .distinctBy { it.url }
    return Releases(
        rows.size,
        rows
            .map {
                if (dex) it.chapter_txt.removePrefix("Ch.").toFloatOrNull() ?: it.chapter_number
                else if (it.chapter_number == -1f && manga != null) {
                    // Parse a copy so Room and the reader retain their own chapter state.
                    val chapter =
                        SChapter.create().apply {
                            name = it.name
                            chapter_number = -1f
                        }
                    try {
                        ChapterRecognition.parseChapterNumber(chapter, manga)
                        chapter.chapter_number
                    } catch (_: IndexOutOfBoundsException) {
                        -1f
                    } catch (_: NumberFormatException) {
                        -1f
                    }
                } else it.chapter_number
            }
            .filter { it.isFinite() && it >= 0 }
            .distinct(),
        rows.maxOfOrNull { it.date_upload }?.takeIf { it > 0 },
        rows
            .mapNotNull { row ->
                // Older extension implementations do not expose the optional language getter.
                val code =
                    try {
                        row.language?.trim()?.lowercase()
                    } catch (_: AbstractMethodError) {
                        null
                    }
                when (code) {
                    null,
                    "",
                    "all",
                    "mul",
                    "other",
                    "und" -> null
                    else -> code
                }
            }
            .toSet(),
    )
}
