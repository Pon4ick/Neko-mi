package org.nekomanga.mi

import androidx.webkit.UserAgentMetadata
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlin.time.Instant
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.mi.compatibility.sourceBrands
import org.nekomanga.mi.compatibility.withSourceDevice

class MihonSourceApiTest {
    @Test
    fun chapterCopiesPreserveExtensionValuesAndLegacyNumbers() {
        val input =
            SChapter.create().apply {
                url = "/entry"
                volume = "02"
                number = "12b"
                contentAccess = SChapter.ContentAccess.Scheduled(Instant.fromEpochSeconds(123))
                stats = SChapter.Stats(100L, 3L)
                note = "extra"
                thumbnail = SChapter.Thumbnail("https://example.org/thumb")
                scanlators = listOf("First, Second", "Third")
            }
        val copy = SChapter.create().apply { copyFrom(input) }
        assertEquals("12b", copy.number)
        assertEquals(12.2f, copy.chapter_number, 0.0001f)
        assertEquals("02", copy.volume)
        assertEquals(input.contentAccess, copy.contentAccess)
        assertEquals(input.stats, copy.stats)
        assertEquals(input.note, copy.note)
        assertEquals(1.0, copy.thumbnail!!.aspectRatio, 0.0)
        assertEquals(input.scanlators, copy.scanlators)
        copy.chapter_number = 3.1256f
        assertEquals("3.126", copy.number)
        assertEquals(3.1256f, copy.chapter_number, 0f)
        copy.chapter_number = -1f
        assertEquals("nan", copy.number)
        copy.number = null
        assertNull(copy.number)
        assertEquals(-1f, copy.chapter_number, 0f)
    }

    @Test
    fun `copyFrom preserves the exact float when the extension number is rounded`() {
        // Given
        val source =
            SChapter.create().apply {
                url = "/fraction"
                chapter_number = 3.1256f
            }
        val copy = SChapter.create()

        // When
        copy.copyFrom(source)

        // Then
        assertEquals(3.1256f, copy.chapter_number, 0f)
        assertEquals("3.126", copy.number)
    }

    @Test
    fun `copyFrom itself preserves the chapter suffix and separate scanlators`() {
        // Given
        val groups = listOf("First, Second", "Third")
        val chapter =
            SChapter.create().apply {
                url = "/12b"
                number = "12b"
                scanlators = groups
            }

        // When
        chapter.copyFrom(chapter)

        // Then
        assertEquals("12b", chapter.number)
        assertEquals(12.2f, chapter.chapter_number, 0f)
        assertEquals(groups, chapter.scanlators)
    }

    @Test
    fun snapshotIsIndependentOfDatabaseMerging() {
        val source =
            SManga.create().apply {
                url = "/1"
                setRating(SManga.Rating(86, 2))
                setAltTitles(listOf("A", "B"))
                stats = SManga.Stats(5L)
                status = SManga.UPCOMING
            }
        val snapshot = source.copy()
        source.title = "Changed"
        assertEquals("", snapshot.title)
        assertEquals(2, snapshot.getRating()?.votes)
        assertEquals(listOf("A", "B"), snapshot.getAltTitles())
        assertEquals(5L, snapshot.stats.views)
        assertEquals(8, snapshot.status)
    }

    @Test
    fun binaryEntryPointsArePresent() {
        assertEquals(Page::class.java, Page::class.java.getConstructor().newInstance().javaClass)
        assertEquals(String::class.java, SChapter::class.java.getMethod("getNumber").returnType)
        assertEquals(
            SChapter.ContentAccess::class.java,
            SChapter::class.java.getMethod("getContentAccess").returnType,
        )
        assertEquals(SManga::class.java, SManga::class.java.getMethod("copy").returnType)
    }

    @Test
    fun chromeHintsMatchTheRequestedDevice() {
        val original = UserAgentMetadata.Builder().setPlatform("Android").setModel("Pixel").build()
        val phone = UserAgentMetadata.Builder(original).withSourceDevice("Android Mobile").build()
        assertTrue(phone.isMobile)
        assertEquals("Pixel", phone.model)
        val desktop =
            UserAgentMetadata.Builder(original).withSourceDevice("Windows NT 10.0").build()
        assertFalse(desktop.isMobile)
        assertEquals("Windows", desktop.platform)
        assertEquals("", desktop.model)
        assertEquals(64, desktop.bitness)
        assertEquals(
            listOf("Chromium", "Not.A/Brand", "Google Chrome"),
            sourceBrands(158, "158.0.8127.42").map { it.brand },
        )
    }
}
