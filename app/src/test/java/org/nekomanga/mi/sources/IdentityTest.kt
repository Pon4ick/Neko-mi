package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.data.database.models.Manga
import org.junit.Assert.*
import org.junit.Test

class IdentityTest {
    @Test
    fun `download keys separate sources and chapter owners`() {
        fun title(id: Long) = Manga.create("/title/a", "A", id)
        assertEquals(2, hashSetOf(title(17), title(18), title(17)).size)
        fun chapter(owner: Long, path: String) =
            ChapterImpl().apply {
                manga_id = owner
                url = path
            }
        val first = chapter(1, "/1")
        val chapters = hashSetOf(first, chapter(1, "/2"), chapter(2, "/1"))
        assertEquals(3, chapters.size)
        assertTrue(chapter(1, "/1") in chapters)
        val dex = chapter(1, "/old").apply { mangadex_chapter_id = "abc" }
        assertTrue(chapter(1, "/new").apply { mangadex_chapter_id = "abc" } in hashSetOf(dex))
    }

    @Test
    fun `unavailable source never shares an invented MangaDex link or credentials`() {
        fun link(url: String) = SourceLinks.extension(Manga.create(url, "A", 17)) { null }
        assertNull(link("/title/a"))
        assertNull(link("https://user:pass@example.org/title/a"))
        assertEquals("https://example.org/title/a", link("https://example.org/title/a"))
    }
}
