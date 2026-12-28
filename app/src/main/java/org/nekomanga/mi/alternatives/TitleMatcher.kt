package org.nekomanga.mi.alternatives

import java.text.Normalizer
import kotlin.math.abs

internal data class MatchMetadata(
    val titles: List<String>,
    val authors: String? = null,
    val artists: String? = null,
    val year: Int? = null,
    val language: String? = null,
    val format: String? = null,
    val identifiers: Map<String, String> = emptyMap(),
    val fullColor: Boolean = false,
)

internal object TitleMatcher {
    private val separators = Regex("[^\\p{L}\\p{M}\\p{Nd}]+")
    private val numbers = Regex("\\p{Nd}+|\\b(?:ii|iii|iv|vi|vii|viii|ix)\\b")
    private val variants =
        Regex(
            "(?<!\\S)(?:spin ?off|side stor(?:y|ies)|gaiden|sequel|prequel|novel|one ?shot|" +
                "anthology|remake|reboot|season|part|zero|origins|returns|extra|special|" +
                "спин офф|гайден|побочная история|новелла|ранобэ|сезон|часть|продолжение|приквел)(?!\\S)",
        )

    fun hasMarkers(label: String) =
        numbers.containsMatchIn(label) || variants.containsMatchIn(label)

    private val creators = Regex("[,;/&\\n]+")
    private val uuid = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    private val cyrillic =
        "a b v g d e zh z i y k l m n o p r s t u f kh ts ch sh shch - y - e yu ya".split(' ')

    /**
     * The first usable title is primary. Scores of 75 suggest a match. Scores of 90 are confident.
     */
    fun score(
        original: MatchMetadata,
        candidate: MatchMetadata,
        distinctDexEntries: Boolean = false,
    ): Int {
        val leftIds = reliableIds(original)
        val rightIds = reliableIds(candidate)
        val shared = leftIds.keys.intersect(rightIds.keys).toMutableSet()
        // A MangaDex UUID identifies an entry, not a work shared by distinct editions.
        if (distinctDexEntries) {
            if ("md" in shared && leftIds["md"] == rightIds["md"]) return 0
            shared.remove("md")
        }
        if (shared.any { leftIds[it] != rightIds[it] }) return 0
        if (shared.isNotEmpty()) return 100

        val left = titles(original)
        val right = titles(candidate)
        if (left.isEmpty() || right.isEmpty()) return 0
        // A shared series alias must not hide a different installment.
        if (left.first().markers != right.first().markers) return 0
        // Localized subtitles and edition suffixes can differ for the same numbered part.
        val target = right.first()
        val numberedMatch =
            if ("part" in target.markers || "season" in target.markers) {
                val part = installment(target.text)
                part?.number != null &&
                    part.key.length >= 8 &&
                    left.take(32).any {
                        it.markers == target.markers && installment(it.text)?.key == part.key
                    }
            } else false
        if (!numberedMatch && hasExtraWords(left.first(), target)) return 0
        // MangaDex can return dozens of localized names. Scan them all for exact matches,
        // but bound the expensive fuzzy comparison matrix.
        val indexed = left.associateBy { it.compact }
        val exact = right.maxOf { b -> indexed[b.compact]?.let { similarity(it, b) } ?: 0 }
        // A shared alias can name a whole series. Without creator evidence, require one
        // primary title to participate, including localized aliases beyond the fuzzy window.
        val primary =
            maxOf(
                if (numberedMatch) 78 else 0,
                left.maxOf { similarity(it, right.first()) },
                right.maxOf { similarity(left.first(), it) },
            )
        val corroborated =
            creatorEvidence(original.authors, candidate.authors) > 0 ||
                creatorEvidence(original.artists, candidate.artists) > 0
        val title =
            when {
                !corroborated -> primary
                exact >= 90 -> exact
                else -> {
                    val candidates = right.take(16)
                    maxOf(
                        primary,
                        exact,
                        left.take(16).maxOf { a -> candidates.maxOf { b -> similarity(a, b) } },
                    )
                }
            }
        if (title == 0) return 0

        // Different romanizations are not proof of different creators. Require a long exact
        // title and keep these matches below the confident threshold.
        fun creator(a: String?, b: String?): Int {
            val evidence = creatorEvidence(a, b)
            if (evidence >= 0 || exact < 90) return evidence
            val scripts =
                a.orEmpty()
                    .filter(Char::isLetter)
                    .map { Character.UnicodeScript.of(it.code) }
                    .toSet()
            val different =
                b.orEmpty().filter(Char::isLetter).none {
                    Character.UnicodeScript.of(it.code) in scripts
                }
            return if (different) -1 else evidence
        }
        val author = creator(original.authors, candidate.authors)
        val artist = creator(original.artists, candidate.artists)
        val year =
            if (
                original.year != null &&
                    candidate.year != null &&
                    original.year > 0 &&
                    candidate.year > 0
            ) {
                when (abs(original.year - candidate.year)) {
                    0 -> 6
                    1 -> 1
                    2,
                    3 -> -8
                    else -> -24
                }
            } else 0
        val format = compare(original.format, candidate.format, 2, -30)
        val language = compare(original.language, candidate.language, 1, -3)
        val total = title + author + artist + year + format + language
        val ceiling =
            when {
                format < 0 || author < -1 || year == -24 -> 74
                author == -1 || artist < 0 || year < 0 -> 89
                title < 75 && author <= 0 && artist <= 0 -> 74
                title in 75..78 && author <= 0 && artist <= 0 -> 89
                else -> 99
            }
        val score = total.coerceIn(0, ceiling)
        return if (distinctDexEntries && score < 90) 0 else score
    }

    private fun reliableIds(metadata: MatchMetadata) = buildMap {
        for ((key, raw) in metadata.identifiers.entries.asSequence().take(32)) {
            if (key.length > 32 || raw.length > 64) continue
            val provider =
                when (normalize(key).replace(" ", "")) {
                    "md",
                    "mangadex" -> "md"
                    "al",
                    "anilist" -> "al"
                    "mal",
                    "myanimelist" -> "mal"
                    "mu",
                    "mangaupdates",
                    "baka" -> "mu"
                    "kt",
                    "kitsu" -> "kt"
                    else -> continue
                }
            val id = raw.trim().lowercase()
            if (provider == "md") {
                if (uuid.matches(id) && id.any { it != '0' && it != '-' }) put(provider, id)
            } else if (id.toLongOrNull()?.let { it > 0 } == true && id.all { it in '0'..'9' }) {
                put(provider, id.trimStart('0'))
            }
        }
    }

    private fun compare(a: String?, b: String?, match: Int, conflict: Int): Int {
        val left = normalize(a)
        val right = normalize(b)
        return when {
            left.isEmpty() || right.isEmpty() -> 0
            left == right -> match
            else -> conflict
        }
    }

    private fun creatorEvidence(a: String?, b: String?): Int {
        fun names(value: String?) =
            value
                ?.takeIf { it.length <= 512 }
                ?.split(creators)
                ?.map { transliterate(normalize(it)).split(' ').sorted().joinToString(" ") }
                ?.filter { it.length >= 2 && it != "unknown" }
                .orEmpty()
        val left = names(a)
        val right = names(b)
        return when {
            left.isEmpty() || right.isEmpty() -> 0
            left.any { it in right } -> 14
            else -> -22
        }
    }

    private fun normalize(value: String?): String {
        if (value.isNullOrEmpty() || value.length > 512) return ""
        val text =
            Normalizer.normalize(value, Normalizer.Form.NFKC)
                .lowercase()
                .replace('ё', 'е')
                .replace('ō', 'o')
                .replace('ū', 'u')
                .replace('ā', 'a')
                .replace('ī', 'i')
                .replace('ē', 'e')
        return separators.replace(text, " ").trim().split(' ').joinToString(" ") {
            when (it) {
                "часть" -> "part"
                "сезон" -> "season"
                else -> it
            }
        }
    }

    private fun transliterate(text: String) = buildString {
        for (c in text) {
            when (c) {
                'ь',
                'ъ' -> continue
                'ё' -> append("yo")
                'і',
                'ї' -> append('i')
                'є' -> append("ye")
                'ґ' -> append('g')
                in 'а'..'я' -> append(cyrillic[c - 'а'])
                else -> append(c)
            }
        }
    }

    private class Title(val text: String) {
        val compact = text.replace(" ", "")
        val latin = transliterate(compact)
        val markers =
            numbers.findAll(text).map { it.value }.toList() +
                variants.findAll(text).map { it.value.replace(" ", "") }.toList()
        val words = text.count { it == ' ' } + 1
    }

    private fun titles(metadata: MatchMetadata) =
        metadata.titles
            .asSequence()
            .take(256)
            .map { normalize(workTitle(it)) }
            .filter { it.length in 1..256 }
            .distinct()
            .map(::Title)
            .toList()

    private fun hasExtraWords(a: Title, b: Title): Boolean {
        if (a.compact == b.compact) return false
        val (shorter, longer) = if (a.text.length < b.text.length) a to b else b to a
        return longer.text.startsWith(shorter.text + " ") ||
            longer.text.endsWith(" " + shorter.text)
    }

    private fun similarity(a: Title, b: Title): Int {
        if (a.markers != b.markers) return 0
        if (a.compact == b.compact) {
            return when (a.compact.length) {
                in 1..2 -> 75
                in 3..4 -> 78
                in 5..7 -> 85
                else -> 92
            }
        }
        val x = a.latin
        val y = b.latin
        val length = minOf(x.length, y.length)
        if (x == y) return if (length >= 5) 84 else 60
        if (length < 6 || a.words != b.words) return 0
        if (x.startsWith(y) || y.startsWith(x) || x.endsWith(y) || y.endsWith(x)) return 0
        val budget = (length / 7).coerceIn(1, 3)
        return if (withinEdits(x, y, 0, 0, budget)) 79 else 0
    }

    // Skip equal runs. Only branch at mismatches, with at most three edits per pair.
    private fun withinEdits(
        a: String,
        b: String,
        startA: Int,
        startB: Int,
        remaining: Int,
    ): Boolean {
        if (abs((a.length - startA) - (b.length - startB)) > remaining) return false
        var i = startA
        var j = startB
        while (i < a.length && j < b.length && a[i] == b[j]) {
            i++
            j++
        }
        if (i == a.length || j == b.length) return true
        if (remaining == 0) return false
        return withinEdits(a, b, i + 1, j + 1, remaining - 1) ||
            withinEdits(a, b, i + 1, j, remaining - 1) ||
            withinEdits(a, b, i, j + 1, remaining - 1) ||
            (i + 1 < a.length &&
                j + 1 < b.length &&
                a[i] == b[j + 1] &&
                a[i + 1] == b[j] &&
                withinEdits(a, b, i + 2, j + 2, remaining - 1))
    }
}
