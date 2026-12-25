package org.nekomanga.mi.bookmarks

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.ui.reader.model.*
import eu.kanade.tachiyomi.ui.reader.viewer.pager.ReaderPagerController
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.ReaderWebtoonController
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.Assert.*
import org.junit.Test

class PageBookmarksTest {
    @Test
    fun `explicit page wins over resume across spreads and split webtoon pages`() {
        val loaded =
            ReaderChapter(
                Chapter.create().apply {
                    id = 9L
                    read = true
                    last_page_read = 3
                },
            )
        val pages = List(4) { ReaderPage(index = it, url = "/$it").apply { chapter = loaded } }
        loaded.state = ReaderChapter.State.Loaded(pages)
        assertTrue(loaded.requestBookmark(2))
        assertFalse(loaded.requestBookmark(4))
        val target = pages[loaded.requestedPage]
        val spread = listOf(ReaderUiItem.Page(pages[0]), ReaderUiItem.Page(pages[1], pages[2]))
        assertEquals(1, ReaderPagerController().findPageIndex(spread, target))
        val vertical = pages.map { ReaderUiItem.Page(it) }
        val webtoon = ReaderWebtoonController()
        assertEquals(2, webtoon.findPageIndex(vertical, target))
        val split = pages.flatMap { page ->
            listOf(0, 500).map { ReaderUiItem.SplitPage(ReaderPageSplit(page, it, 500)) }
        }
        assertEquals(4, webtoon.findPageIndex(split, target))
        assertTrue(loaded.requestBookmark(0))
        assertEquals(0, loaded.requestedPage)
        assertEquals(3, loaded.chapter.last_page_read)
        assertTrue(loaded.chapter.read)
    }

    @Test
    fun `page metadata round trips without local ids or preview bytes`() {
        val manga =
            listOf(
                BackupManga(SourceManager.getId("en"), "/manga/a", "A"),
                BackupManga(17, "/manga/a", "A"),
            )
        val pages = manga.mapIndexed { i, m ->
            BookmarkBackup(m.source, m.url, "/chapter", i, 100L, "猫")
        }
        fun roundTrip(backup: Backup) =
            ProtoBuf.decodeFromByteArray(
                Backup.serializer(),
                ProtoBuf.encodeToByteArray(Backup.serializer(), backup),
            )
        assertTrue(roundTrip(Backup(manga)).miPages.isEmpty())
        val restored = roundTrip(Backup(manga, miPages = pages)).miPages
        assertEquals(pages, restored)
        assertEquals(PageBookmark(93, "/chapter", 0, 100L, "猫"), restored.first().restore(93))
        assertNull(restored.last().copy(page = -1).restore(93))
    }

    @Test
    fun `filter and search include missing chapters and use displayed page numbers`() {
        val a = BookmarkRow(1, "/a", 0, 20, "", "Beta", 1, "Prologue", 0f)
        val b = BookmarkRow(2, "/b", 8, 10, "Sunrise", "Alpha", null, null, null)
        val rows = listOf(a, b)
        assertEquals(listOf(b), rows.selectBookmarks("sun", true, BookmarkOrder.Newest))
        assertEquals(listOf(b), rows.selectBookmarks("9", false, BookmarkOrder.Newest))
        assertEquals(listOf(a), rows.selectBookmarks(" PROLOGUE ", false, BookmarkOrder.Newest))
        assertTrue(rows.selectBookmarks("beta", true, BookmarkOrder.Newest).isEmpty())
        assertEquals(listOf(b, a), rows.selectBookmarks("", false, BookmarkOrder.Title))
        assertEquals(listOf(b, a), rows.selectBookmarks("", false, BookmarkOrder.Oldest))
    }
}
