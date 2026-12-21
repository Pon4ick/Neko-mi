package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.SourceManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.data.database.mapper.toEntity
import org.nekomanga.data.database.model.LibraryMangaRaw
import org.nekomanga.data.extensions.ChapterAccess

class ChapterVisibilityTest {
    @Test
    fun restrictedTitleWithoutChaptersInLaterBatchDropsStaleCounts() = runBlocking {
        val rows =
            (1L..2001L).map { owner ->
                val source = if (owner % 2 == 0L) SourceManager.possibleIds.first() else 12345L
                val manga =
                    Manga.create("/title/${owner / 2}", "Title", source).apply { id = owner }
                LibraryMangaRaw(manga.toEntity(), "unread", "read", 9, 0, 1)
            }
        val batches = mutableListOf<Int>()
        val result =
            ChapterVisibility.library(
                rows + rows.map { it.copy(category = 2) },
                { _, _, _ -> ChapterAccess(downloadsOnly = true) },
                { ids ->
                    batches.add(ids.size)
                    ids.filterNot { it == 2001L }
                        .map { owner ->
                            Chapter.create().apply {
                                id = owner
                                manga_id = owner
                                bookmark = true
                            }
                        }
                },
            ) { _, _ ->
                true
            }
        assertEquals(listOf(400, 400, 201), batches)
        assertEquals(4002, result.size)
        assertSame(rows[1], result[1])
        assertEquals(1, result[1998].bookmarkCount)
        for (row in listOf(result[2000], result.last())) {
            assertEquals(0, row.bookmarkCount)
            assertTrue(row.unread.isEmpty() && row.hasRead.isEmpty())
        }
    }

    @Test
    fun oneAccessSnapshotPerTitlePreservesOfflineBookmarksAndDexCounts() = runBlocking {
        fun row(owner: Long, source: Long): LibraryMangaRaw {
            val manga = Manga.create("/same", "Title", source).apply { id = owner }
            return LibraryMangaRaw(manga.toEntity(), "unread", "read", 9, 0, 1)
        }
        val dex = row(1, SourceManager.possibleIds.first())
        val restricted = row(2, 12345)
        val independent = row(3, 54321)
        val chapters =
            List(1000) { index ->
                Chapter.create().apply {
                    id = index + 1L
                    manga_id = 2L
                    url = "/chapter/$index"
                    read = true
                    bookmark = true
                    last_page_read = 5
                }
            }
        val reads = mutableListOf<Long>()
        val queries = mutableListOf<List<Long>>()
        val result =
            ChapterVisibility.library(
                listOf(dex, restricted, restricted.copy(category = 2), independent),
                { _, id, _ ->
                    reads.add(id)
                    ChapterAccess(downloadsOnly = id == 2L)
                },
                { ids ->
                    queries.add(ids)
                    chapters
                },
            ) { chapter, manga ->
                manga.id == 2L && chapter.id == 42L
            }
        assertEquals(listOf(2L, 3L), reads)
        assertEquals(listOf(listOf(2L)), queries)
        assertSame(dex, result.first())
        assertSame(independent, result.last())
        assertEquals(listOf(9, 1, 1, 9), result.map { it.bookmarkCount })
        assertTrue(result[1].unread.isEmpty() && result[1].hasRead.isNotEmpty())
        assertTrue(chapters.all { it.bookmark && it.read && it.last_page_read == 5 })
    }
}
