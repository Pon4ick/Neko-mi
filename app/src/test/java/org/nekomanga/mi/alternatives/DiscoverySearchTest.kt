package org.nekomanga.mi.alternatives

import com.github.michaelbull.result.getOrElse
import com.skydoves.sandwich.ApiResponse
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.network.services.MangaDexService
import eu.kanade.tachiyomi.network.services.NetworkServices
import eu.kanade.tachiyomi.source.online.handlers.SearchHandler
import eu.kanade.tachiyomi.source.online.models.dto.MangaAttributesDto
import eu.kanade.tachiyomi.source.online.models.dto.MangaDataDto
import eu.kanade.tachiyomi.source.online.models.dto.MangaListDto
import io.mockk.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.domain.filter.DexFilters
import org.nekomanga.domain.filter.Filter
import org.nekomanga.domain.filter.QueryType
import org.nekomanga.domain.site.MangaDexPreferences
import tachiyomi.core.preference.Preference
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class DiscoverySearchTest {
    private val english = "Attack on Titan"
    private val primary = "Shingeki no Kyojin"
    private val dto =
        MangaDataDto(
            id = "a96676e5-8ae2-425e-b549-7f15dd34a6d8",
            type = "manga",
            attributes =
                MangaAttributesDto(
                    title = mapOf("ja-ro" to primary),
                    altTitles =
                        List(20) { buildJsonObject { put("fr", "Localized name $it") } } +
                            buildJsonObject { put("en", english) },
                    description = JsonObject(emptyMap()),
                    links = buildJsonObject { put("mal", "23390") },
                    originalLanguage = "ja",
                    lastVolume = null,
                    lastChapter = null,
                    contentRating = null,
                    publicationDemographic = null,
                    status = null,
                    year = 2009,
                    tags = emptyList(),
                ),
            relationships = emptyList(),
        )

    @Test
    fun searchExposesLateLocalizedAliasWithoutChangingOrdinarySearchResults() = runTest {
        val previous = Injekt
        Injekt = InjektScope(DefaultRegistrar())
        try {
            val api = mockk<MangaDexService>()
            val response = MangaListDto(1, 0, 2, "ok", listOf(dto))
            coEvery { api.search(any()) } returns ApiResponse.Success(response)
            Injekt.addSingleton(mockk<NetworkServices> { every { service } returns api })
            val quality = mockk<Preference<Int>> { every { get() } returns 0 }
            Injekt.addSingleton(
                mockk<MangaDexPreferences> { every { coverQuality() } returns quality },
            )
            val handler = SearchHandler()
            val filters =
                DexFilters(
                    query = Filter.Query(english, QueryType.Title),
                    contentRatings = emptyList(),
                )
            val ordinary =
                handler.search(1, filters).getOrElse { error("Ordinary search failed: $it") }
            val observed = mutableListOf<MangaListDto>()
            val discovery =
                handler
                    .search(1, filters) { observed.add(it) }
                    .getOrElse { error("Discovery failed: $it") }
            assertEquals(ordinary, discovery)
            assertTrue(ordinary.hasNextPage)
            val row = ordinary.sourceManga.single()
            assertEquals(primary, row.title)
            assertEquals("/title/${dto.id}", row.url)
            val metadata = observed.single().data.single().discoveryMetadata(row.title)
            assertTrue(metadata.titles.indexOf(english) > 16)
            assertEquals("23390", metadata.identifiers["mal"])
            val owner = Manga.create("/aot", english, 17).matchMetadata()
            assertTrue(TitleMatcher.score(owner, metadata) >= 90)
            assertTrue(TitleMatcher.score(metadata, owner) >= 90)
            val details = MatchMetadata(listOf(primary)).withFallback(metadata)
            assertTrue(TitleMatcher.score(owner, details) >= 90)
            coVerify(exactly = 2) { api.search(any()) }
        } finally {
            Injekt = previous
        }
    }

    @Test
    fun sharedAliasAloneCannotLinkUnrelatedPrimaryTitles() {
        val owner =
            Manga.create("/other", "The Last Fortress", 17)
                .apply {
                    description =
                        "The protagonist reads Shingeki no Kyojin.\nOther names: Attack on Titan | Последняя крепость"
                }
                .matchMetadata()
        assertEquals(listOf("The Last Fortress", english, "Последняя крепость"), owner.titles)
        val dex = dto.discoveryMetadata(primary)
        assertTrue(TitleMatcher.score(owner, dex) < 75)
        assertTrue(TitleMatcher.score(dex, owner) < 75)
        val creator = "Hajime Isayama"
        assertTrue(
            TitleMatcher.score(owner.copy(authors = creator), dex.copy(authors = creator)) >= 90,
        )
    }
}
