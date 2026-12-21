package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.data.download.DownloadManager
import org.nekomanga.data.database.dao.LibraryDao
import org.nekomanga.data.database.mapper.toManga
import org.nekomanga.data.database.model.LibraryMangaRaw
import org.nekomanga.data.database.repository.ChapterRepository
import org.nekomanga.data.extensions.ChapterAccess
import org.nekomanga.data.extensions.SourceSessions
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object ChapterVisibility {
    private val downloads by lazy { Injekt.get<DownloadManager>() }
    private val chapters by lazy { Injekt.get<ChapterRepository>() }

    fun visible(manga: Manga, chapter: Chapter): Boolean {
        if (SourceResolver.supportsDexAccount(manga)) return true
        val access = SourceSessions.read(manga.source, manga.id ?: return false, manga.url)
        return access.allows(chapter.id ?: return false, false) ||
            downloads.isChapterDownloaded(chapter, manga)
    }

    // Keep Room's fast aggregate for unrestricted titles. Only rebuild restricted rows.
    suspend fun library(rows: List<LibraryMangaRaw>): List<LibraryMangaRaw> =
        library(rows, SourceSessions::read, { chapters.getChaptersForMangaIds(it) }) {
            chapter,
            manga ->
            downloads.isChapterDownloaded(chapter, manga)
        }

    internal suspend fun library(
        rows: List<LibraryMangaRaw>,
        read: (Long, Long, String) -> ChapterAccess,
        load: suspend (List<Long>) -> List<Chapter>,
        downloaded: (Chapter, Manga) -> Boolean,
    ): List<LibraryMangaRaw> {
        val restricted =
            rows
                .asSequence()
                .map { it.manga }
                .distinctBy { it.id }
                .filterNot { SourceResolver.isMangaDex(it.source, it.url) }
                .mapNotNull {
                    val access = read(it.source, it.id, it.url)
                    if (access.downloadsOnly || access.hidden.isNotEmpty()) it.id to (it to access)
                    else null
                }
                .toMap()
        if (restricted.isEmpty()) return rows
        val counts =
            restricted.keys
                .chunked(400)
                .flatMap { ids ->
                    load(ids)
                        .groupBy { it.manga_id }
                        .map { (id, list) ->
                            val (entity, access) = restricted.getValue(requireNotNull(id))
                            val manga = entity.toManga()
                            val available = list.filter { chapter ->
                                val chapterId = chapter.id ?: return@filter false
                                access.allows(chapterId, false) || downloaded(chapter, manga)
                            }
                            id to
                                Counts(
                                    aggregate(available.filterNot { it.read }),
                                    aggregate(available.filter { it.read }),
                                    available.count { it.bookmark },
                                )
                        }
                }
                .toMap()
        return rows.map { row ->
            if (row.manga.id !in restricted) return@map row
            // A restricted title can lose its last chapter between the two reads.
            val count = counts[row.manga.id] ?: Counts("", "", 0)
            row.copy(unread = count.unread, hasRead = count.read, bookmarkCount = count.bookmarks)
        }
    }

    private data class Counts(val unread: String, val read: String, val bookmarks: Int)

    private fun aggregate(list: List<Chapter>) =
        list
            .groupingBy { (it.scanlator ?: "N/A") to it.uploader.orEmpty() }
            .eachCount()
            .entries
            .joinToString(LibraryDao.RAW_CHAPTER_SEPARATOR) { (key, count) ->
                key.first +
                    LibraryDao.RAW_SCANLATOR_TYPE_SEPARATOR +
                    key.second +
                    LibraryDao.RAW_CHAPTER_COUNT_SEPARATOR +
                    count
            }
}
