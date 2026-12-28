package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.source.model.MangaTag
import java.text.Normalizer
import org.nekomanga.R

internal enum class Relation(val label: Int) {
    PART(R.string.alt_numbered),
    PREQUEL(R.string.alt_prequel),
    SEQUEL(R.string.alt_sequel),
    SPIN_OFF(R.string.alt_spin_off),
    SIDE(R.string.alt_side),
    OTHER(R.string.alt_other_story),
    ADAPTATION(R.string.alt_adaptation),
}

internal val defaultRelations = Relation.entries.toSet() - Relation.ADAPTATION

internal data class SeriesPart(
    val number: Int?,
    val relation: Relation = Relation.PART,
    val sameEdition: Boolean = true,
)

internal data class Installment(val stem: String, val number: Int?, val kind: String) {
    val key = stem.lowercase().replace(punctuation, "").replace('ё', 'е')
}

private val punctuation = Regex("[^\\p{L}\\p{Nd}]+")
private val numbered =
    Regex(
        """(?iu)(?:^|[\s:–—,./()\-]+)(?:(part|часть|ч\.|season|сезон)\s*[:.#№\-]?\s*)?(\d{1,2}|viii|vii|iii|vi|iv|ix|ii|xi{0,2}|i|v)(?=$|[\s:–—,./()\-])""",
    )
private val roman = listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii")
private val side =
    Regex(
        """(?iu)\s*[:–—\- ]\s*(?:(spin[ -]?off|спин[ -]?офф)|side stor(?:y|ies)|gaiden|гайден|побочная история)(?![\p{L}\p{Nd}])""",
    )

internal fun installment(title: String): Installment? {
    if (title.length !in 3..256) return null
    val text = Normalizer.normalize(title, Normalizer.Form.NFKC).trim()
    fun stem(index: Int) = text.take(index).trimEnd { !it.isLetterOrDigit() }
    side.find(text)?.let {
        return Installment(stem(it.range.first), null, if (it.groups[1] == null) "side" else "spin")
    }
    for (match in numbered.findAll(text)) {
        val (_, label, raw) = match.groupValues
        val n = raw.toIntOrNull() ?: (roman.indexOf(raw.lowercase()) + 1)
        if (n == 0) continue
        if (
            label.isEmpty() &&
                (match.range.last != text.lastIndex || raw.length == 1 && raw.first().isLetter())
        )
            continue
        val base = stem(match.range.first)
        if (base.isEmpty()) continue
        return Installment(
            base,
            n,
            if (label.lowercase() in listOf("season", "сезон")) "season" else "part",
        )
    }
    return null
}

// Compare edition labels from the catalog. A subtitle alone is not an edition.
private val editionSuffix = Regex("""(?:\(([^()]+)\)|\[([^\[\]]+)]|【([^【】]+)】)$""")
private val editionSeparator = Regex("""\s+[-–—]\s+""")

private val colorTag = MangaTag.FULL_COLOR.prettyPrint.lowercase()
private val colorTerms = colorTag.split(' ').filter { it.length >= 5 }

private fun String.isColorLabel() =
    split(' ').any { word -> colorTerms.any { word.startsWith(it) } }

// Search the work across editions. Keep the original titles for display and part ranking.
internal fun workTitle(name: String): String {
    if (name.length !in 3..256 || name.last() !in ")］）]】") return name
    val text = Normalizer.normalize(name, Normalizer.Form.NFKC)
    val suffix = editionSuffix.find(text) ?: return name
    val label = suffix.value.lowercase().replace(punctuation, " ").trim()
    if (label.none(Char::isLetter) || TitleMatcher.hasMarkers(label)) return name
    val base = text.take(suffix.range.first).trimEnd()
    if (base.count(Char::isLetterOrDigit) < 5) return name
    return if (label.isColorLabel() || installment(base)?.number != null) base else name
}

private fun MatchMetadata.editions(): Set<String> = buildSet {
    if (fullColor) add(colorTag)
    for (name in titles.take(32)) {
        if (name.length !in 3..256) continue
        val text = Normalizer.normalize(name, Normalizer.Form.NFKC).trim()
        val suffix =
            editionSuffix.find(text)?.value
                ?: run {
                    // A dash after an existing subtitle can introduce a separate edition label.
                    val subtitle = text.substringAfter(':', "").trim()
                    editionSeparator.find(subtitle)?.let { subtitle.substring(it.range.last + 1) }
                }
                ?: continue
        val label = suffix.lowercase().replace(punctuation, " ").trim().replace('ё', 'е')
        if (label.none(Char::isLetter) || numbered.containsMatchIn(label)) continue
        add(label)
        // Bridge a catalog tag and inflected forms of its significant words.
        if (label.isColorLabel()) add(colorTag)
    }
}

private fun Set<String>.matchesEdition(other: Set<String>): Boolean {
    if (isEmpty() || other.isEmpty()) return isEmpty() && other.isEmpty()
    return any { a ->
        other.any { b ->
            a == b || a.startsWith("$b ") || b.startsWith("$a ")
        }
    }
}

internal class SeriesIndex(metadata: MatchMetadata) {
    private val editions = metadata.editions()
    private val names = metadata.titles.take(32).filter { it.length in 3..256 }
    private val original = names.firstNotNullOfOrNull(::installment)
    private val roots =
        names
            .mapTo(hashSetOf()) { name ->
                installment(name)?.key
                    ?: name.lowercase().replace(punctuation, "").replace('ё', 'е')
            }
            .filter { it.length >= 4 }
            .toSet()

    fun numberedPart(other: MatchMetadata, number: Int, relation: Relation = Relation.PART) =
        SeriesPart(number, relation, editions.matchesEdition(other.editions()))

    fun classify(other: MatchMetadata, settings: AlternativeSettings): SeriesPart? {
        if (!settings.series || roots.isEmpty()) return null
        for (title in other.titles.take(32)) {
            val part = installment(title) ?: continue
            if (part.key !in roots) continue
            if (part.number == null) {
                val type = if (part.kind == "spin") Relation.SPIN_OFF else Relation.SIDE
                return if (
                    type in settings.relations && (original == null || original.number != null)
                )
                    SeriesPart(null, type)
                else null
            }
            if (Relation.PART !in settings.relations) return null
            if (original?.number == part.number || original == null && part.number == 1) return null
            if (original != null && original.kind != part.kind) return null
            return numberedPart(other, part.number)
        }
        return null
    }
}

internal fun List<Candidate>.seriesCards(owner: String?): List<Candidate> =
    sortedWith(
            compareBy<Candidate> { it.stale }
                .thenByDescending { it.part?.sameEdition == true }
                .thenByDescending { it.source == owner }
                .thenBy { it.key },
        )
        .distinctBy { item ->
            item.part?.number?.let { "part:$it" } ?: item.title.lowercase().replace(punctuation, "")
        }
        .sortedBy { it.part?.number ?: Int.MAX_VALUE }
        .take(32)

internal fun MatchMetadata.searchPlan(languages: Set<String>, series: Boolean): List<String> {
    val aliases = queries(languages).map(::workTitle)
    val primary = aliases.firstOrNull() ?: return emptyList()
    val stem =
        if (series)
            aliases.firstNotNullOfOrNull(::installment)?.stem?.takeIf {
                it.count(Char::isLetterOrDigit) >= 4
            }
        else null
    val cleaned = punctuation.replace(primary, " ").trim().replace('ё', 'е').replace('Ё', 'Е')
    return (listOfNotNull(primary, stem) + aliases + cleaned)
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
        .take(3)
}

internal fun MatchMetadata.withAlias(alias: String?) =
    if (alias == null) this else copy(titles = titles + alias)

internal fun List<Candidate>.uniqueDexMatch() = filter {
    !it.stale && it.part == null && it.score >= 90
}
    .singleOrNull()
    ?.metadata

internal fun MatchMetadata.retryAlias(previous: List<String>, languages: Set<String>): String? {
    if (previous.size >= 3) return null
    return queries(languages).map(::workTitle).firstOrNull { name ->
        name.count(Char::isLetterOrDigit) >= 4 && previous.none { it.equals(name, true) }
    }
}
