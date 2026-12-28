package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.model.MangaTag
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.models.dto.MangaDataDto
import eu.kanade.tachiyomi.source.online.utils.MdUtil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.nekomanga.constants.MdConstants

private fun JsonElement?.strings(): List<String> =
    when (this) {
        is JsonPrimitive -> listOfNotNull(contentOrNull)
        is JsonObject -> values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonArray -> take(128).flatMap { if (it is JsonArray) emptyList() else it.strings() }
        else -> emptyList()
    }

// Only explicit title fields are aliases. Do not treat prose or user-edited display names as
// titles.
private val aliasLine =
    Regex(
        """(?im)^\s*(?:alt(?:ernative)? titles?|other names?|original title|synonyms?|альтернативные названия|другие названия|оригинальное название)\s*[:：]\s*([^\r\n]+)""",
    )

internal fun SManga.extensionAliases(): List<String> = buildList {
    val host = this@extensionAliases as? Manga
    if (host != null) {
        for (field in
            listOf("altTitles", "alt_titles", "alternativeTitles", "aliases", "originalTitle")) {
            addAll(host.memo[field].strings())
        }
    }
    val header = description.orEmpty().take(4096)
    // Some extensions put a localized title on its own line just before the star rating.
    val beforeRating = header.substringBefore("★", "").trim()
    if (beforeRating.length in 2..180 && '\n' !in beforeRating && header.contains("★★")) {
        add(beforeRating)
    }
    for (match in aliasLine.findAll(header).take(4)) {
        addAll(match.groupValues[1].split(';', '|', '／', '、', '/'))
    }
}

internal fun MangaDataDto.discoveryMetadata(primary: String): MatchMetadata {
    fun creators(type: String) =
        relationships
            .filter { it.type == type }
            .mapNotNull { it.attributes?.name }
            .distinct()
            .joinToString(", ")
            .ifBlank { null }
    val aliases =
        attributes.title.values.filterNotNull() +
            attributes.altTitles.orEmpty().flatMap { it.strings() }
    return MatchMetadata(
        titles =
            (listOf(primary) + aliases.map { MdUtil.cleanString(it) })
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinctBy { it.lowercase() },
        authors = creators(MdConstants.Types.author),
        artists = creators(MdConstants.Types.artist),
        year = attributes.year,
        language = attributes.originalLanguage,
        fullColor = attributes.tags.any { it.id == MangaTag.FULL_COLOR.uuid },
        identifiers =
            buildMap {
                put("md", id)
                val links = attributes.links as? JsonObject
                for (provider in listOf("al", "mal", "kt", "mu")) {
                    (links?.get(provider) as? JsonPrimitive)?.contentOrNull?.let {
                        put(provider, it)
                    }
                }
            },
    )
}

internal fun MatchMetadata.withFallback(other: MatchMetadata?): MatchMetadata {
    if (other == null) return this
    return copy(
        titles = (titles + other.titles).distinctBy { it.lowercase() },
        authors = authors?.takeIf { it.isNotBlank() } ?: other.authors,
        artists = artists?.takeIf { it.isNotBlank() } ?: other.artists,
        year = year ?: other.year,
        language = language ?: other.language,
        format = format ?: other.format,
        fullColor = fullColor || other.fullColor,
        identifiers = other.identifiers + identifiers,
    )
}
