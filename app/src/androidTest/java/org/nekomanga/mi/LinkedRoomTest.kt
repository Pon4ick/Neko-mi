package org.nekomanga.mi

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.data.database.models.Manga
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.mapper.toEntity
import org.nekomanga.mi.linking.TitleGroup
import org.nekomanga.mi.linking.groups

class LinkedRoomTest {
    @Test
    fun rolesSurviveReopenAndUnlinkPreservesOwners() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "link-test-${UUID.randomUUID()}"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        val group = TitleGroup(listOf(1, 2, 3), 2, 3, 1)
        try {
            val initial = open()
            try {
                group.members.forEach { id ->
                    val entity =
                        Manga.create("/same", "Same", 100 + id)
                            .toEntity()
                            .copy(id = id, favorite = id == 1L)
                    initial.mangaDao().insertManga(entity)
                }
                initial.links().applySelection(null, group)
                assertEquals(3, initial.mangaDao().getFavoriteMangaList().size)
            } finally {
                initial.close()
            }
            val db = open()
            try {
                val dao = db.links()
                assertEquals(group, dao.all().groups().single())
                dao.restore(listOf(group.copy(primary = 1)))
                assertEquals(group, dao.all().groups().single())
                val pair = group.remove(2)!!
                db.mangaDao().updateFavorite(2, false)
                dao.applySelection(group, pair)
                assertTrue(db.mangaDao().getMangaById(2)!!.favorite)
                assertEquals(pair, dao.all().groups().single())
                db.mangaDao().updateFavorite(3, false)
                dao.applySelection(pair, TitleGroup(listOf(1)))
                assertTrue(dao.all().isEmpty())
                group.members.forEach { id ->
                    val entity = db.mangaDao().getMangaById(id)!!
                    assertEquals(100 + id, entity.source)
                    assertTrue(entity.favorite)
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
