package org.nekomanga.mi.alternatives

import com.skydoves.sandwich.getOrThrow
import eu.kanade.tachiyomi.network.services.NetworkServices
import eu.kanade.tachiyomi.source.online.utils.toBasicManga
import org.nekomanga.core.network.ProxyRetrofitQueryMap
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.presentation.screens.browse.DEX
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun AlternativeSettings.relation(value: String): Relation? =
    when (value.lowercase()) {
        "prequel" -> Relation.PREQUEL
        "sequel" -> Relation.SEQUEL
        "spin_off",
        "spinoff" -> Relation.SPIN_OFF
        "side_story",
        "main_story" -> Relation.SIDE
        "alternate_story",
        "alternative_story",
        "other" -> Relation.OTHER
        "adaptation",
        "based_on" -> Relation.ADAPTATION
        else -> null
    }?.takeIf { series && it in relations }

// Unlike the Similar screen, discovery must restrict the batch to the selected ratings.
internal suspend fun SeriesIndex.dexSeries(
    id: String,
    key: DiscoveryKey,
    seen: Set<String>,
): List<Candidate> {
    if (key.ratings.isEmpty()) return emptyList()
    val api = Injekt.get<NetworkServices>().service
    val links =
        api.relatedManga(id)
            .getOrThrow()
            .data
            .mapNotNull { row ->
                val target = row.relationships.firstOrNull()?.id ?: return@mapNotNull null
                if (target == id || target in seen) return@mapNotNull null
                target to (key.settings.relation(row.attributes.relation) ?: return@mapNotNull null)
            }
            .take(24)
            .toMap()
    if (links.isEmpty()) return emptyList()
    val query =
        ProxyRetrofitQueryMap(
            mutableMapOf(
                "limit" to links.size,
                "ids[]" to links.keys.toList(),
                "contentRating[]" to key.ratings.toList(),
            ),
        )
    val quality = Injekt.get<MangaDexPreferences>().coverQuality().get()
    return api.search(query).getOrThrow().data.mapNotNull { dto ->
        val relation = links[dto.id] ?: return@mapNotNull null
        if (dto.attributes.contentRating !in key.ratings) return@mapNotNull null
        val manga = dto.toBasicManga(quality)
        if (key.isCurrent(DEX, manga.url)) return@mapNotNull null
        val number =
            if (relation == Relation.SEQUEL || relation == Relation.PREQUEL)
                installment(manga.title)?.number
            else null
        if (number != null && Relation.PART !in key.settings.relations) return@mapNotNull null
        Candidate(
            DEX,
            manga.url,
            manga.title,
            manga.thumbnail_url.orEmpty(),
            0,
            part =
                if (number == null) SeriesPart(null, relation)
                else numberedPart(dto.discoveryMetadata(manga.title), number, relation),
        )
    }
}
