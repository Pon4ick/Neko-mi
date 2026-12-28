package org.nekomanga.mi.alternatives

import org.junit.Assert.*
import org.junit.Test

class SeriesDiscoveryTest {
    private val settings = AlternativeSettings()

    @Test
    fun independentSearchScopesShareOnlyEligibleLanguages() {
        val catalog = AlternativeSource("a", "A", setOf("en", "ru", "fr"), null)
        val split =
            settings.copy(automatic = false, languages = setOf("en"), seriesLanguages = setOf("ru"))
        val auto = split.searchScope(false)
        assertFalse(auto.alternativesFor(catalog))
        assertTrue(auto.partsFor(catalog, null))
        assertEquals(setOf("ru"), auto.queryLanguages(catalog, null))
        assertEquals(setOf("ru", "en"), split.searchScope(true).queryLanguages(catalog, null))
        assertEquals(
            setOf("en"),
            split.copy(seriesSources = setOf("b")).queryLanguages(catalog, null),
        )
        assertFalse(split.copy(allSeriesSources = false).partsFor(catalog, "b"))
        assertTrue(split.copy(allSeriesSources = false).partsFor(catalog, "a"))
        assertFalse(split.copy(series = false).autoSearch)
        assertFalse(
            settings.copy(seriesAutomatic = false).searchScope(false).partsFor(catalog, "a"),
        )
    }

    private val owner =
        MatchMetadata(
            listOf(
                "Невероятные приключения ДжоДжо. Часть 1: Призрачная кровь",
                "JoJo's Bizarre Adventure Part 1: Phantom Blood",
            ),
        )
    private val series = SeriesIndex(owner)

    private fun classify(title: String) = series.classify(MatchMetadata(listOf(title)), settings)

    @Test
    fun recognizesNumberedSiblingsWithoutReclassifyingTheCurrentPart() {
        assertEquals(
            2,
            classify("Невероятные приключения ДжоДжо — Часть 2: Боевая тенденция")?.number,
        )
        assertEquals(3, classify("JoJo's Bizarre Adventure Part III: Stardust Crusaders")?.number)
        assertNull(classify("JoJo's Bizarre Adventure Part 1"))
        assertNull(classify("Another Adventure Part 2"))
        assertNull(classify("JoJo's Bizarre Adventure Season 2"))
        assertNull(classify("JoJo's Bizarre Adventure 2024"))
        assertTrue(
            TitleMatcher.score(
                owner,
                MatchMetadata(listOf("JoJo's Bizarre Adventure Part 2: Battle Tendency")),
            ) < 75,
        )
    }

    @Test
    fun localizedSubtitlesNeedTheSameSeriesAndPart() {
        val current =
            MatchMetadata(
                listOf("Long Adventure Part 7 (Colored)", "Долгое приключение — Часть 7: Забег"),
            )
        fun score(title: String) = TitleMatcher.score(current, MatchMetadata(listOf(title)))
        assertTrue(score("Долгое приключение Часть 7: Гонка") in 75..89)
        assertTrue(score("Долгое приключение Часть 8: Гонка") < 75)
        assertTrue(score("Долгое приключение Часть 7: Гонка Gaiden") < 75)
        assertTrue(score("Другое приключение Часть 7: Гонка") < 75)
    }

    @Test
    fun editionLabelsDoNotNarrowSearchOrHideLocalizedAlternatives() {
        val english = "Long Adventure — Part 7: Steel Ball Run"
        val russian = "Невероятные Приключения ДжоДжо — Часть 7: Стил-Болл-Ран"
        val plain = MatchMetadata(listOf(english, russian), authors = "Aki Ito")
        val special = plain.copy(titles = listOf("$english (Archive Print)", "$russian [В цвете]"))
        for (language in listOf("ru", "en")) {
            for (series in listOf(true, false)) {
                val plan = plain.searchPlan(setOf(language), series)
                assertEquals(plan, special.searchPlan(setOf(language), series))
                assertTrue(plan.size <= 3)
            }
        }
        val localized =
            MatchMetadata(listOf("Невероятное Приключение ДжоДжо Часть 7: Стил-Болл-Ран"))
        val translated = MatchMetadata(listOf("Another name Part 7", english), authors = "Ito Aki")
        for (other in listOf(localized, translated, plain)) {
            val score = TitleMatcher.score(plain, other)
            assertTrue(score >= 75)
            assertEquals(score, TitleMatcher.score(special, other))
            assertEquals(score, TitleMatcher.score(other, special))
        }
        for (suffix in listOf("Part 8", "Spin-off", "Побочная история", "Novel", "2025")) {
            assertTrue(
                suffix,
                TitleMatcher.score(special, MatchMetadata(listOf("$english ($suffix)"))) < 75,
            )
        }
        assertEquals("Winter Garden (After Dark)", workTitle("Winter Garden (After Dark)"))
    }

    @Test
    fun plansQueriesByLanguageAndStopsAtThree() {
        val english = owner.searchPlan(setOf("en"), true)
        assertEquals(owner.titles.last(), english.first())
        assertEquals("JoJo's Bizarre Adventure", english[1])
        assertEquals(3, english.size)
        assertNull(owner.retryAlias(english, setOf("en")))
        assertEquals(owner.titles.first(), owner.retryAlias(listOf(english.first()), setOf("ru")))
        assertFalse(owner.searchPlan(setOf("en"), false).contains(english[1]))
    }

    @Test
    fun groupsResultsByPartAndKeepsThemOutOfReview() {
        fun part(source: String, n: Int) =
            Candidate(source, "/$n", "$source $n", "", 0, previewId = -1, part = SeriesPart(n))
        val ownerPart = part("owner", 2)
        val items = listOf(part("a", 10), part("b", 2), ownerPart)
        assertEquals(listOf(ownerPart, items.first()), items.seriesCards("owner"))
        val match = Candidate("a", "/other", "Other", "", 92, previewId = -2)
        assertEquals(items, (items + match).replace(match, match.copy(score = 0)))
        assertNull(listOf(match, match.copy(url = "/different")).uniqueDexMatch())
    }

    @Test
    fun editionWinsAcrossSourcesAndFallsBackForMissingParts() {
        fun select(suffix: String): List<String> {
            val index = SeriesIndex(MatchMetadata(listOf("Long Adventure Part 1: Dawn$suffix")))
            fun card(source: String, path: String, title: String): Candidate {
                val part = index.classify(MatchMetadata(listOf(title)), settings)
                return Candidate(
                    source,
                    path,
                    title,
                    "",
                    0,
                    previewId = -1,
                    part = requireNotNull(part),
                )
            }
            return listOf(
                    card("home", "plain", "Long Adventure Part 2: Noon"),
                    card("other", "color", "Long Adventure Part 2: Noon (Colored Ban)"),
                    card("home", "only", "Long Adventure Part 3: Dusk"),
                    card("home", "local", "Long Adventure Part 4: Night (Colored)"),
                    card("other", "remote", "Long Adventure Part 4: Night [Colored]"),
                )
                .seriesCards("home")
                .map { it.url }
        }
        assertEquals(listOf("color", "only", "local"), select(" (Colored)"))
        assertEquals(listOf("plain", "only", "local"), select(""))
    }

    @Test
    fun editionUsesLocalizedAliasesAndCatalogTagsWithoutAListOfNames() {
        val index =
            SeriesIndex(
                MatchMetadata(
                    listOf(
                        "Long Adventure Part 1 (Archive Print)",
                        "Долгое приключение Часть 1 [Архив]",
                    ),
                ),
            )
        fun same(title: String) =
            index.classify(MatchMetadata(listOf(title)), settings)?.sameEdition
        assertEquals(true, same("Долгое приключение Часть 3: Ночь (архив)"))
        assertEquals(true, same("Long Adventure Part 2: Dawn — Archive Print"))
        assertEquals(false, same("Long Adventure Part 2: Dawn (Digital)"))
        assertNull(same("Long Adventure Part 1 (Digital)"))

        val tagged = SeriesIndex(owner.copy(fullColor = true))
        val next = MatchMetadata(listOf("JoJo's Bizarre Adventure Part 2"))
        assertFalse(tagged.numberedPart(next, 2).sameEdition)
        assertTrue(tagged.numberedPart(next.copy(fullColor = true), 2, Relation.SEQUEL).sameEdition)
        assertTrue(
            tagged
                .numberedPart(MatchMetadata(listOf("Long Adventure Part 2 (Colored)")), 2)
                .sameEdition,
        )
    }

    @Test
    fun pendingDetailChecksDoNotFlashRejectedMatches() {
        val item = Candidate("source", "/title", "Non-Human", "", 92, previewId = -10)
        assertFalse(item.readyForDisplay(true, emptySet()))
        assertFalse(item.readyForDisplay(false, setOf(item.key)))
        assertTrue(item.copy(checked = 1).readyForDisplay(true, setOf(item.key)))
        assertTrue(item.readyForDisplay(false, emptySet()))
        val page = DiscoveryPage(listOf(item), 1, 0)
        assertTrue(page.reviewed(item, item.copy(score = 0)).items.isEmpty())
    }

    @Test
    fun optionalRelationsAndNormalizedNames() {
        assertEquals(Relation.SPIN_OFF, settings.relation("spin_off"))
        val onlySides = settings.copy(relations = setOf(Relation.SIDE))
        assertNull(onlySides.relation("spin_off"))
        assertNull(onlySides.relation("sequel"))
        assertEquals(Relation.SIDE, onlySides.relation("side_story"))
        val index = SeriesIndex(MatchMetadata(listOf("Long Adventure")))
        fun classify(suffix: String) =
            index.classify(MatchMetadata(listOf("Long Adventure $suffix")), onlySides)
        assertNull(classify("Part 2"))
        assertNull(classify("Spin-off"))
        assertEquals(Relation.SIDE, classify("Побочная история")?.relation)
        assertNull(settings.relation("adaptation"))
        assertNull(settings.relation("alternate_version"))
        assertEquals(
            Relation.ADAPTATION,
            settings.copy(relations = setOf(Relation.ADAPTATION)).relation("adaptation"),
        )
        assertTrue(
            TitleMatcher.score(
                MatchMetadata(listOf("Чёрный клевер")),
                MatchMetadata(listOf("Черный клевер")),
            ) >= 90,
        )
    }
}
