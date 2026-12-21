package org.nekomanga.usecases.chapters

import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.data.database.models.uuid
import eu.kanade.tachiyomi.source.online.handlers.StatusHandler
import eu.kanade.tachiyomi.util.system.withNonCancellableContext
import org.nekomanga.domain.chapter.ChapterItem
import org.nekomanga.domain.chapter.ChapterMarkActions
import org.nekomanga.domain.site.MangaDexPreferences
import org.nekomanga.mi.sources.SourceResolver

/** Given a list of chapters this attempts to mark them read/unread on the MangaDex website */
class MarkChaptersRemote(
    private val statusHandler: StatusHandler,
    private val mangaDexPreferences: MangaDexPreferences,
) {
    suspend fun forManga(
        markAction: ChapterMarkActions,
        manga: Manga,
        chapters: List<ChapterItem>,
    ) {
        if (SourceResolver.supportsDexAccount(manga)) invoke(markAction, manga.uuid(), chapters)
    }

    suspend operator fun invoke(
        markAction: ChapterMarkActions,
        mangaUuid: String,
        chapterItems: List<ChapterItem>,
        skipSync: Boolean = false,
    ) {
        val syncRead =
            when (markAction) {
                is ChapterMarkActions.PreviousRead,
                is ChapterMarkActions.Read -> true
                is ChapterMarkActions.PreviousUnread,
                is ChapterMarkActions.Unread -> false
                else -> null
            }
        if (syncRead != null && !skipSync && mangaDexPreferences.readingSync().get()) {

            val (mergedChapters, nonMergedChapters) =
                chapterItems.map { it.chapter }.partition { it.isMergedChapter() }

            withNonCancellableContext {
                if (nonMergedChapters.isNotEmpty()) {
                    statusHandler.markChaptersStatus(
                        mangaUuid,
                        nonMergedChapters.map { it.mangaDexChapterId },
                        syncRead,
                    )
                }
                if (mergedChapters.isNotEmpty()) {
                    statusHandler.markMergedChaptersStatus(
                        mergedChapters.map { it.toSChapter() },
                        syncRead,
                    )
                }
            }
        }
    }
}
