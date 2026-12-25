package org.nekomanga.mi.sources

import androidx.room.withTransaction
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.coroutines.CancellationException
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.repository.ChapterRepository
import org.nekomanga.data.database.repository.MangaRepository
import org.nekomanga.data.extensions.ChapterAccess
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.SourceError
import org.nekomanga.data.extensions.SourceSessions
import org.nekomanga.data.extensions.SourceUpdateFailure
import org.nekomanga.data.extensions.applySourceMetadata
import org.nekomanga.data.extensions.sourceError
import org.nekomanga.domain.manga.MangaItem
import org.nekomanga.domain.manga.toManga
import org.nekomanga.mi.compatibility.SourceCompatibility
import uy.kohesive.injekt.injectLazy

internal data class ExtensionUpdate(
    val added: List<Chapter>,
    val detailsLoaded: Boolean,
    val chaptersLoaded: Boolean,
    val failure: SourceError?,
) {
    fun libraryChapters(): List<Chapter> {
        if (!chaptersLoaded) throw SourceUpdateFailure(failure ?: SourceError.Other)
        return added
    }
}

internal class ExtensionUpdater {
    private val db: AppDatabase by injectLazy()
    private val chapters: ChapterRepository by injectLazy()
    private val titles: MangaRepository by injectLazy()

    suspend fun update(item: MangaItem, fetchDetails: Boolean = true): ExtensionUpdate {
        val session = SourceSessions.version(item.source)
        val source = requireNotNull(ExtensionTitles.resolve(item.source))
        var failure = SourceError.Other
        suspend fun <T> attempt(block: suspend () -> T): T? =
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = maxOf(failure, e.sourceError())
                null
            }
        val update =
            try {
                source.getMangaUpdate(
                    item.toManga(),
                    chapters.getChaptersForManga(item.id),
                    fetchDetails,
                    true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ChapterAccess.denied(e.sourceError())?.let {
                    SourceSessions.save(item, session, it)
                }
                throw SourceUpdateFailure(e.sourceError())
            }
        val details = if (fetchDetails) attempt { update.manga() } else null
        val releases = attempt {
            update.chapters().filter { it.url.isNotBlank() }.distinctBy { it.url }
        }
        val denied = ChapterAccess.denied(failure)
        val trackOmissions =
            denied != null ||
                SourceCompatibility.tracksOmissions(item.source, ExtensionTitles.key(item.source))
        var access = denied
        var added = emptyList<Chapter>()
        SourceSessions.serialized(item.source) {
            if (session != SourceSessions.version(item.source))
                throw CancellationException("Source session changed")
            db.withTransaction {
                val manga = requireNotNull(titles.getMangaById(item.id))
                require(manga.source == item.source && manga.url == item.url)
                if (details != null) manga.applySourceMetadata(details)
                if (releases != null) {
                    val saved = chapters.getChaptersForManga(item.id).associateBy { it.url }
                    val now = System.currentTimeMillis()
                    val rows = releases.mapIndexed { index, release ->
                        val row =
                            saved[release.url]
                                ?: release.toChapter().apply {
                                    manga_id = item.id
                                    date_fetch = now - index
                                }
                        row.applyRelease(release, source.lang)
                        row
                    }
                    rows.assignReadingOrder()
                    access =
                        if (trackOmissions)
                            ChapterAccess.fromList(failure, rows.isEmpty()) {
                                val available = rows.mapNotNullTo(mutableSetOf()) { it.id }
                                saved.values.mapNotNullTo(mutableSetOf()) {
                                    it.id?.takeUnless(available::contains)
                                }
                            }
                        else ChapterAccess()
                    val (new, existing) = rows.partition { it.id == null }
                    if (new.isNotEmpty()) {
                        chapters.insertChapters(new)
                        val urls = new.mapTo(mutableSetOf()) { it.url }
                        added = chapters.getChaptersForManga(item.id).filter { it.url in urls }
                        manga.last_update = now
                    }
                    if (existing.isNotEmpty()) chapters.updateChapters(existing)
                }
                manga.initialized = manga.initialized || (details != null && releases != null)
                titles.updateManga(manga)
            }
            access?.let { SourceSessions.save(item, session, it) }
        }
        return ExtensionUpdate(
            added,
            details != null,
            releases != null,
            failure.takeIf { (fetchDetails && details == null) || releases == null },
        )
    }

    private fun Chapter.applyRelease(release: SChapter, lang: String) {
        name = release.name
        chapter_title = release.name
        chapter_number = release.chapter_number
        chapter_txt =
            release.number?.takeUnless { it == "nan" || it == "-2" }
                ?: chapter_number.takeIf { it >= 0 }?.toString()?.removeSuffix(".0").orEmpty()
        vol = release.volume?.takeUnless { it == "nan" } ?: release.vol
        date_upload = release.date_upload
        scanlator = release.scanlator
        language = lang
    }
}

internal fun List<Chapter>.assignReadingOrder() {
    // Count adjacent changes so a volume reset or an extra does not reorder the entire series.
    var numbers = 0
    var dates = 0
    var previousNumber: Float? = null
    var previousDate: Long? = null
    for (chapter in this) {
        val number = chapter.chapter_number
        if (number.isFinite() && number >= 0) {
            previousNumber?.let { numbers += number.compareTo(it) }
            previousNumber = number
        }
        val date = chapter.date_upload
        if (date > 0) {
            previousDate?.let { dates += date.compareTo(it) }
            previousDate = date
        }
    }
    val direction = if (numbers != 0) numbers else dates
    // Neko reads source order ascending and smart order descending. Keep ties in source order.
    forEachIndexed { index, chapter ->
        chapter.source_order = if (direction < 0) lastIndex - index else index
        chapter.smart_order = if (direction > 0) lastIndex - index else index
    }
}
