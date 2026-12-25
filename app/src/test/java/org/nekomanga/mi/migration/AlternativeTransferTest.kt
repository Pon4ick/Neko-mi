package org.nekomanga.mi.migration

import androidx.room.withTransaction
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.Manga
import eu.kanade.tachiyomi.source.online.utils.FollowStatus
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.entity.*
import org.nekomanga.data.database.mapper.toEntity
import org.nekomanga.mi.sources.ChapterVisibility
import org.nekomanga.mi.storage.SourceBinding

class AlternativeTransferTest {
    private val db = mockk<AppDatabase>(relaxed = true)
    private val dao = mockk<TransferDao>()
    private val old =
        Manga.create("/old", "Original", 17)
            .toEntity()
            .copy(id = 1, favorite = true, followStatus = FollowStatus.READING)
    private val target =
        Manga.create("/new", "Alternative", 18)
            .toEntity()
            .copy(
                id = 2,
                dateAdded = 123,
                userTitle = "My title",
                followStatus = FollowStatus.ON_HOLD,
            )
    private val incoming =
        Chapter.create()
            .apply {
                id = 10
                manga_id = 1
                url = "/one"
                name = "Chapter 1"
                chapter_number = 1f
                language = "en"
                scanlator = "Group"
                bookmark = true
                last_page_read = 8
                pages_left = 4
            }
            .toEntity()
    private val local =
        incoming.copy(
            id = 20,
            mangaId = 2,
            url = "/local",
            bookmark = false,
            lastPageRead = 3,
            pagesLeft = 9,
        )
    private val guard = AlternativeGuard(1, 2, setOf(20L), "provider")
    private val pairs = mapOf(10L to 20L)

    @Before
    fun setup() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        val transaction = slot<suspend () -> Any?>()
        coEvery { db.withTransaction(capture(transaction)) } coAnswers
            {
                transaction.captured.invoke()
            }
        mockkObject(ChapterVisibility)
        every { ChapterVisibility.visible(any(), any()) } answers { secondArg<Chapter>().id != 22L }
        every { db.transfers() } returns dao
        coEvery { db.mangaDao().getMangaById(1) } returns old
        coEvery { db.mangaDao().getMangaById(2) } returns target
        coEvery { db.sourceBindings().find(18) } returns SourceBinding(18, "provider", "Provider")
        coEvery { db.links().all() } returns emptyList()
        coEvery { dao.lookup(18, "/new") } returns listOf(target)
        coEvery { dao.chapters(1) } returns listOf(incoming)
        coEvery { dao.chapters(2) } returns
            listOf(local, local.copy(id = 21, isUnavailable = true), local.copy(id = 22))
        coEvery { dao.history(1) } returns listOf(HistoryEntity(3, 10, 100, 50))
        coEvery { dao.history(2) } returns listOf(HistoryEntity(4, 20, 200, 30))
        coEvery { dao.categories(any()) } returns emptyList()
        coEvery { dao.tracks(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        unmockkObject(ChapterVisibility)
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun commitRejectsChangedPinsEligibilityOrBindingBeforeWrites() = runTest {
        val preview = db.plan(1, 2, "provider")
        assertEquals(setOf(20L), preview.availableDestination().keys)
        for (invalid in
            listOf(
                guard.copy(source = 9),
                guard.copy(target = 9),
                guard.copy(eligible = setOf(20L, 22L)),
            )) {
            val failure = runCatching {
                db.commitTransfer(preview, pairs, Options(), invalid)
            }
                .exceptionOrNull()
            assertTrue(failure is IllegalStateException)
        }
        for (blocked in listOf(21L, 22L)) {
            val failure = runCatching {
                db.commitTransfer(preview, mapOf(10L to blocked), Options(), guard)
            }
                .exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
        coEvery { db.sourceBindings().find(18) } returns SourceBinding(18, "rebound", "Provider")
        val failure = runCatching {
            db.commitTransfer(preview, pairs, Options(), guard)
        }
            .exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        coVerify(exactly = 0) {
            dao.update(any<ChapterEntity>())
            dao.update(any<MangaEntity>())
            dao.update(any<HistoryEntity>())
        }
    }

    @Test
    fun changedProgressOrEmptyEligibilityInvalidatesConfirmation() = runTest {
        val preview = db.plan(1, 2)
        coEvery { dao.chapters(2) } returns preview.to.chapters.map { it.copy(lastPageRead = 6) }
        val changed = runCatching {
            db.commitTransfer(preview, pairs, Options(), guard)
        }
            .exceptionOrNull()
        assertTrue(changed is IllegalStateException)
        every { ChapterVisibility.visible(any(), any()) } returns false
        val hidden = db.plan(1, 2)
        val empty = runCatching {
            db.commitTransfer(hidden, emptyMap(), Options(), guard.copy(eligible = emptySet()))
        }
            .exceptionOrNull()
        assertTrue(empty is IllegalStateException)
    }

    @Test
    fun statusConfirmationIsIndependentOfProgressReplacementOnlyForAlternatives() = runTest {
        val plan = db.plan(1, 2)
        val replace = Options(replace = true)
        assertEquals(FollowStatus.READING, plan.resultStatus(Options(), null))
        assertEquals(FollowStatus.ON_HOLD, plan.resultStatus(replace, guard))
        val confirmed = guard.copy(replaceStatus = true)
        assertEquals(FollowStatus.READING, plan.resultStatus(Options(), confirmed))
        assertEquals(FollowStatus.ON_HOLD, plan.resultStatus(Options(status = false), confirmed))
        val favorite = plan.copy(to = plan.to.copy(title = target.copy(favorite = true)))
        assertEquals(FollowStatus.ON_HOLD, favorite.resultStatus(Options(), null))
        assertEquals(FollowStatus.READING, favorite.resultStatus(replace, null))
        assertEquals(FollowStatus.ON_HOLD, favorite.resultStatus(replace, guard))
        val fresh =
            plan.copy(
                to = plan.to.copy(title = target.copy(followStatus = FollowStatus.UNFOLLOWED)),
            )
        assertEquals(FollowStatus.READING, fresh.resultStatus(Options(), guard))
    }

    @Test
    fun alternativePreservesConflictingPagesHistoryIdentityAndLocalMetadata() = runTest {
        val preview = db.plan(1, 2, "provider")
        assertTrue(local.conflicts(incoming))
        val expected = local.copy(bookmark = true)
        val history = HistoryEntity(4, 20, 200, 50)
        val saved = target.copy(favorite = true)
        coEvery { dao.update(expected) } just Runs
        coEvery { dao.update(history) } just Runs
        coEvery { dao.update(saved) } just Runs
        db.commitTransfer(preview, pairs, Options(), guard)
        coVerify(exactly = 1) {
            dao.update(expected)
            dao.update(history)
            dao.update(saved)
        }
        coVerify(exactly = 0) { dao.retain(any()) }
    }

    @Test
    fun ordinaryMigrationCanReplaceProgressAndFavoriteStatusWithoutProviderPin() = runTest {
        coEvery { db.mangaDao().getMangaById(2) } returns target.copy(favorite = true)
        val preview = db.plan(1, 2)
        val expected = local.copy(lastPageRead = 8, pagesLeft = 4, bookmark = true)
        val saved = target.copy(favorite = true, followStatus = FollowStatus.READING)
        coEvery { dao.update(expected) } just Runs
        coEvery { dao.update(saved) } just Runs
        db.commitTransfer(preview, pairs, Options(replace = true, history = false))
        coVerify(exactly = 1) {
            dao.update(expected)
            dao.update(saved)
        }
        coVerify(exactly = 0) { db.sourceBindings().find(any()) }
    }

    @Test
    fun copiesOnlyMissingCategoriesAndUniqueSupportedTrackers() = runTest {
        val track = TrackEntity(8, 1, 1, 42, null, "Original", 5f, 20, 1, 0f, "url", 0, 0)
        val duplicate = track.copy(trackServiceId = 2)
        val existing = track.copy(trackServiceId = 3, mangaId = 2)
        val destination = db.plan(1, 2).to.copy(categories = listOf(4), tracks = listOf(existing))
        val category = MangaCategoryEntity(mangaId = 2, categoryId = 5)
        val copied = track.copy(id = 0, mangaId = 2)
        coEvery { dao.insert(category) } just Runs
        coEvery { dao.insert(copied) } just Runs
        dao.addAssociations(
            2,
            destination,
            listOf(4, 5, 5),
            listOf(
                track,
                duplicate,
                duplicate.copy(mediaId = 9),
                track.copy(trackServiceId = 3),
                track.copy(trackServiceId = 999),
            ),
        )
        coVerify(exactly = 1) {
            dao.insert(category)
            dao.insert(copied)
        }
    }
}
