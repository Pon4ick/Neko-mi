package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.model.SChapter
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.constants.MdConstants

class ChapterComparisonTest {
    private fun chapter(path: String, number: Float = -1f) =
        SChapter.create().apply {
            url = path
            name = "Winter Garden Chapter 12.5"
            chapter_number = number
            language = "en"
            date_upload = 50
        }

    @Test
    fun extensionRecognitionUsesACopyAndCountsDistinctNumbersAhead() {
        val row = chapter("/a")
        val rows =
            listOf(
                row,
                chapter("/a", 100f),
                chapter("/b", 12.5f),
                chapter("/c", 12f),
                chapter("/d").apply { name = "Afterword" },
            )
        val releases = rows.releases(manga = Manga.create("/winter", "Winter Garden", 17))
        assertEquals(ChapterSummary(4, 12.5f, 50, 1), releases.summary(12f))
        assertEquals(-1f, row.chapter_number, 0f)
        assertEquals("Winter Garden Chapter 12.5", row.name)
    }

    @Test
    fun dexPrefersChapterTextAndIgnoresUnavailableOrFilteredRows() {
        val rows =
            listOf(
                chapter("/a", 100f).apply { chapter_txt = "Ch.8.5" },
                chapter("/b", 7f).apply { chapter_txt = "Extra" },
                chapter("/c", 20f).apply {
                    isUnavailable = true
                    date_upload = 200
                },
                chapter("/d", 30f).apply { language = "ja" },
                chapter("/e", 40f).apply {
                    scanlator = MdConstants.UnsupportedOfficialGroupList.first()
                },
                chapter("", 50f),
            )
        val releases = rows.releases(setOf("en"), dex = true)
        assertEquals(ChapterSummary(2, 8.5f, 50, 2), releases.summary(6f))
        assertEquals(0, releases.summary().ahead)
        assertEquals(
            ChapterSummary(0, null, null),
            rows.releases(setOf("ru"), dex = true).summary(),
        )
    }
}
