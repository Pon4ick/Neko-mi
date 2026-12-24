package org.nekomanga.domain.manga

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.ui.reader.domain.WebtoonPageDetector
import eu.kanade.tachiyomi.ui.reader.settings.ReadingModeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderModeTest {
    private val rtl = ReadingModeType.RIGHT_TO_LEFT.flagValue
    private val webtoon = ReadingModeType.WEBTOON.flagValue

    @Test
    fun localizedTagsWorkOnFirstOpenAndWithPreviouslySavedDefault() {
        for (tag in
            listOf(
                "Вебтун",
                "ВЕБ-ТУН",
                "Манхва",
                "Лонг стрип",
                "웹툰",
                "Long Strip",
                "Webtoon",
                "Manhwa",
            )) {
            val manga = Manga.create("/title", "Title", 123L).apply { genre = "Comic, $tag, Drama" }
            assertEquals(tag, webtoon, manga.defaultReaderType())
            val item = MangaItem(genre = listOf("Comic", tag, "Drama"), viewerFlags = 0)
            assertEquals(tag, webtoon, item.effectiveReadingMode(rtl))
        }
    }

    @Test
    fun requiresThreeDistinctTallPagesDespiteCoverAndRetries() {
        val detector = WebtoonPageDetector(3)
        assertFalse(detector.record(0, 1200, 1800))
        assertFalse(detector.record(2, 800, 2400))
        assertFalse(detector.record(2, 800, 2400))
        assertFalse(detector.record(1, 0, 9000))
        assertFalse(detector.record(5, 800, 8000))
        assertFalse(detector.record(3, 800, 2399))
        assertFalse(detector.record(4, 800, 8000))
        assertTrue(detector.record(1, 800, 3200))
    }

    @Test
    fun shortChaptersRequireEveryPageToBeTall() {
        for (pageCount in 1..4) {
            val detector = WebtoonPageDetector(5)
            for (index in 0 until pageCount) {
                assertEquals(index == pageCount - 1, detector.record(index, 800, 2400, pageCount))
            }
        }
        val mixed = WebtoonPageDetector(5)
        assertFalse(mixed.record(0, 800, 1200, pageCount = 2))
        assertFalse(mixed.record(1, 800, 2400, pageCount = 2))
    }

    @Test
    fun honorsEachPageThreshold() {
        for (required in 1..5) {
            val detector = WebtoonPageDetector(required)
            for (index in 0..4) {
                assertEquals(index + 1 >= required, detector.record(index, 800, 4000))
            }
        }
    }

    @Test
    fun pageDetectionOnlyOverridesTheAutomaticFallback() {
        val item = MangaItem(viewerFlags = 0)
        assertEquals(rtl, item.effectiveReadingMode(rtl, false))
        assertEquals(webtoon, item.effectiveReadingMode(rtl, true))
        assertEquals(rtl, item.copy(viewerFlags = rtl).effectiveReadingMode(rtl, true))
        assertEquals(rtl, item.copy(genre = listOf("Comic")).effectiveReadingMode(rtl, true))
    }

    @Test
    fun respectsExplicitModeAndDoesNotGuessFromColor() {
        val item = MangaItem(genre = listOf("Цветной", "Вебтун"), viewerFlags = rtl)
        assertEquals(rtl, item.effectiveReadingMode(webtoon))
        assertEquals(rtl, MangaItem(genre = listOf("Цветной", "Манга")).effectiveReadingMode(rtl))
        assertEquals(ReadingModeType.LEFT_TO_RIGHT.flagValue, readerTypeForTags(listOf("Manhua")))
    }
}
