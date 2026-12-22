package org.nekomanga.mi.linking

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.ui.manga.MangaConstants.ScanlatorFilter
import eu.kanade.tachiyomi.ui.manga.MangaConstants.ScanlatorOption
import eu.kanade.tachiyomi.util.manga.toDisplayManga
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.constants.MdConstants
import org.nekomanga.domain.chapter.ChapterItem
import org.nekomanga.domain.chapter.toSimpleChapter
import org.nekomanga.domain.manga.LibraryMangaItem
import org.nekomanga.mi.backup.BackupSources

class TitleLinksTest {
    @Test
    fun previouslyHiddenSourceReturnsWhenBothTitlesUseIt() {
        val hidden = setOf("17")
        val sameSource = listOf("17", "17").toSet()
        assertTrue(hidden.validHiddenSources(sameSource).isEmpty())
        assertEquals(hidden, hidden.validHiddenSources(sameSource + "18"))
        assertTrue(hidden.validHiddenSources(setOf("18", "19")).isEmpty())
    }

    @Test
    fun linkedSelectionOverridesStaleRowsBeforePersistence() {
        val first = ScanlatorOption("Owner", true)
        val second = ScanlatorOption("Other title")
        val stale = ScanlatorFilter(listOf(first, second))
        val both = setOf(first.name).withScanlatorChange(second.copy(disabled = true))
        assertTrue(stale.withSelection(both).scanlators.all { it.disabled })
        val latest = both.withScanlatorChange(first.copy(disabled = false))
        assertEquals(
            listOf(second.name),
            stale.withSelection(latest).scanlators.filter { it.disabled }.map { it.name },
        )
        assertFalse(
            stale.withSelection(latest.withScanlatorChange(null)).scanlators.any { it.disabled },
        )
    }

    @Test
    fun linkedSourcesDropSyntheticDexButKeepRealMergeChoices() {
        val dex = ScanlatorOption(MdConstants.name)
        val single = ScanlatorFilter(listOf(dex))
        assertTrue(single.legacySources(false).isEmpty())
        assertTrue(single.legacySources(true).isEmpty())
        val merged = ScanlatorFilter(listOf(dex, ScanlatorOption("Legacy")))
        assertEquals(merged.scanlators, merged.legacySources(true))
        assertTrue(single.withSelection(setOf(dex.name)).legacySources(true).single().disabled)
    }

    @Test
    fun filteredCardRetainsCategoryOwnerAndUnlinkRestoresOriginals() {
        val cards = titles.map {
            LibraryMangaItem(
                it.toDisplayManga(),
                null,
                null,
                category = it.id!!.toInt(),
                isMerged = it.id == 3L,
            )
        }
        val catalog = cards.associateBy { it.displayManga.mangaId }
        val owners = group.members.associateWith { group }
        val card = cards.linkedCards(owners, catalog).single()
        assertEquals(3L, card.displayManga.mangaId)
        assertTrue(card.isMerged)
        assertEquals(1L, card.displayManga.currentArtwork.mangaId)
        val filtered = cards.take(2).linkedCards(owners, catalog).single()
        assertEquals(1, filtered.category)
        assertSame(cards, cards.linkedCards(emptyMap(), catalog))
        assertEquals(3L, cards.last().displayManga.currentArtwork.mangaId)
    }

    private val titles =
        listOf(17L, 18L, SourceManager.getId("ru")).mapIndexed { index, source ->
            Manga.create("/title/12345678-1234-1234-1234-123456789abc", "Same", source).apply {
                id = index + 1L
            }
        }
    private val group = TitleGroup(listOf(1, 2, 3), 3, 1, 2)

    @Test
    fun backupRebindsOnlySuccessfulOwners() {
        val links = LinkBackup.export(group.rows(), titles)
        val rows = titles.map { BackupManga(it.source, it.url, it.title) }
        val data = ProtoBuf.encodeToByteArray(Backup.serializer(), Backup(rows, miLinks = links))
        val saved = ProtoBuf.decodeFromByteArray(Backup.serializer(), data).miLinks.single()
        val restored = titles.associate {
            BackupSources.identity(it.source, it.url) to it.id!! + 10
        }
        val full = saved.resolve(restored)!!
        assertEquals(13L, full.primary)
        assertEquals(11L, full.cover)
        assertEquals(12L, full.metadata)
        val pair = saved.resolve(restored.filterValues { it != 13L })!!
        assertEquals(listOf(11L, 12L), pair.members)
        assertEquals(11L, pair.primary)
        assertNull(saved.resolve(restored.filterValues { it == 11L }))
        assertNull(saved.copy(entries = saved.entries + saved.entries.first()).resolve(restored))
        assertTrue(LinkBackup.export(group.rows(), titles.take(1)).isEmpty())
    }

    @Test
    fun unlinkReassignsOnlyLostRoles() {
        val pair = group.rows().groups().single().remove(3)!!
        assertEquals(1L, pair.primary)
        assertEquals(2L, pair.metadata)
        assertNull(pair.remove(2))
        assertEquals(3L, group.primary)
    }

    @Test
    fun identicalChapterNumbersKeepOwnersAndLocalCopies() {
        val rows = titles.map { owner ->
            val chapter =
                Chapter.create().apply {
                    id = owner.id!! + 30
                    manga_id = owner.id
                    chapter_number = 1f
                    url = "/same"
                }
            Release(owner, chapter, true, accessible(true, false, chapter))
        }
        val releases =
            combineReleases(arrayOf(rows, listOf(rows.first().copy(owner = titles.last()))))
        assertEquals(listOf(31L, 32L, 33L), releases.map { it.chapter.id })
        assertTrue(releases.all { it.available })
        assertFalse(accessible(false, false, rows.first().chapter))
    }

    @Test
    fun filteringAndBulkActionsRespectIdentityEvenWhenNamesMatch() {
        val releases = titles.map { owner ->
            val chapter =
                Chapter.create().apply {
                    id = owner.id!! + 30
                    manga_id = owner.id
                    chapter_number = 1f
                    name = "One"
                    url = "/same"
                }
            Release(owner, chapter, true, true)
        }
        val shown = releases.visibleReleases(setOf("18"))
        val batches =
            shown
                .map { ChapterItem(it.chapter.toSimpleChapter()!!, sourceLabel = "Same") }
                .byOwner()
        assertEquals(listOf(1L, 3L), batches.map { it.single().chapter.mangaId })
        assertEquals(2L, releases.visibleReleases(setOf("dex", "17")).single().owner.id)
        assertEquals(3, releases.visibleReleases(emptySet()).size)
    }

    @Test
    fun failedMemberDoesNotCancelOtherSources() = runBlocking {
        val attempts = mutableListOf<Long>()
        val failed =
            updateSeparately(group.members) {
                attempts.add(it)
                if (it == 2L) error("offline")
                true
            }
        assertEquals(group.members, attempts)
        assertEquals(listOf(2L), failed)
    }
}
