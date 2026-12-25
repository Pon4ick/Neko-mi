package org.nekomanga.mi

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.data.download.DownloadProvider
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.mapper.toChapter
import org.nekomanga.data.database.mapper.toManga
import org.nekomanga.mi.backup.*
import org.nekomanga.mi.bookmarks.BookmarkMigration
import org.nekomanga.mi.linking.TitleGroup
import org.nekomanga.mi.linking.groups
import org.nekomanga.mi.migration.*

class TransferDatabaseTest {
    private inline fun <T> AppDatabase.use(block: (AppDatabase) -> T): T =
        try {
            block(this)
        } finally {
            close()
        }

    @Test
    fun mihonExportSurvivesRetryUpgradeAndExplicitPairing() = runBlocking {
        // Mihon 0.21.3 export of two synthetic entries. Settings stripped.
        val data =
            "H4sIAAAAAAAC/+Nay8jx8OPC8/OevucT4tBPrUjMLchJleINLklMTzVTcEnNzVcwdGDMaLgw9f8ewyZGcy4emCL95AxDIV63zKLiEoXkjMSCktQiKe5gsJRCSWpirgajAZMvA0ODfRZTdW0HI8MkRnEORgEGLc7gyrySjNSSzGQPxgVs/w9e19/BxnCITQLVZAGIjRJrpJvYQfrZG45f/LrBhGsyI8cjAu41Itu9zMjuJcFVQkJcfBAXOCeWpKbnF1VKMK5iE+Rig4SfACyEEWJGAjBfAAC0koIPggEAAA=="
        val file = MihonReader.read(Base64.decode(data, Base64.DEFAULT).inputStream())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "transfer-${UUID.randomUUID()}.db"
        val downloads = context.cacheDir.resolve(name)
        val provider = DownloadProvider(context)
        fun Snapshot.page() =
            downloads
                .resolve(provider.getMangaDirName(title.toManga()))
                .resolve(provider.getChapterDirName(chapters.single().toChapter()))
                .resolve("001.png")
        fun open() =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(TransferMigration, BookmarkMigration)
                .build()
        try {
            val saved =
                open().use { db ->
                    val preview = db.inspect(file)
                    assertEquals(2, preview.missing.size)
                    db.importMihon(preview, false)
                    val imported = db.inspect(file)
                    db.importMihon(imported, false)
                    assertEquals(imported, db.inspect(file))
                    val entries = imported.rows.map { it.local!! }
                    assertEquals(2, entries.map { it.title.id }.distinct().size)
                    assertEquals(1, entries.sumOf { it.tracks.size })
                    for (entry in entries) {
                        assertEquals("/example", entry.title.url)
                        assertEquals(imported.categories.single().id, entry.categories.single())
                        assertTrue(entry.chapters.single().bookmark)
                        assertTrue(entry.history.values.single().lastRead > 0)
                    }
                    val (first, second) = entries
                    val old = first.title.id
                    val new = second.title.id
                    val plan = db.plan(old, new)
                    val src = first.chapters.single()
                    val dst = second.chapters.single()
                    val pairs = mapOf(src.id to dst.id)
                    // Exercise production path rules without writing into the user's downloads.
                    val page = first.page()
                    check(page.parentFile!!.mkdirs())
                    page.outputStream().use { out ->
                        check(
                            Bitmap.createBitmap(3, 5, Bitmap.Config.ARGB_8888)
                                .compress(Bitmap.CompressFormat.PNG, 100, out),
                        )
                    }
                    db.transfers().update(dst.copy(lastPageRead = 77, bookmark = false))
                    assertTrue(runCatching { db.commitTransfer(plan, pairs, Options()) }.isFailure)
                    val conflict = db.inspect(file)
                    assertEquals(1, conflict.conflicts)
                    db.importMihon(conflict, false)
                    assertEquals(77, db.plan(old, new).to.chapters.single().lastPageRead)
                    db.commitTransfer(db.plan(old, new), pairs, Options(replace = true))
                    val result = db.plan(old, new)
                    assertEquals(src.lastPageRead, result.to.chapters.single().lastPageRead)
                    assertEquals(dst.id, result.to.chapters.single().id)
                    assertEquals(first, result.from)
                    assertEquals(5, BitmapFactory.decodeFile(result.from.page().path).height)
                    assertFalse(result.to.page().exists())
                    db.links().change(null, TitleGroup(listOf(old, new)))
                    db.inspect(file)
                }
            // Recreate schema 48 in this disposable database only.
            SQLiteDatabase.openDatabase(
                    context.getDatabasePath(name).path,
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                )
                .use { sql ->
                    sql.execSQL("DROP TABLE mi_pages")
                    sql.execSQL("DROP TABLE mi_retained")
                    sql.version = 48
                }
            open().use { db ->
                assertEquals(saved, db.inspect(file))
                assertEquals(2, db.links().all().groups().single().members.size)
                assertTrue(db.transfers().retained().isEmpty())
            }
        } finally {
            downloads.deleteRecursively()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun rollbackRetryAndLinkedArchive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val owners =
                listOf(17L, 18L, 19L).map {
                    ForeignTitle(
                        it,
                        "/same",
                        "Example",
                        true,
                        10,
                        0,
                        listOf(7),
                        emptyList(),
                        emptyMap(),
                        emptyList(),
                    )
                }
            val file = MihonFile(owners, mapOf(7L to "Test"), 0, 0, 0, 0, 0)
            val plan = db.inspect(file)
            assertEquals(setOf(17L, 18L, 19L), plan.missing)
            val sql = db.openHelper.writableDatabase
            sql.execSQL(
                "CREATE TRIGGER stop_import BEFORE INSERT ON manga WHEN NEW.source=18 BEGIN SELECT RAISE(ABORT, 'test'); END",
            )
            assertTrue(runCatching { db.importMihon(plan, false) }.isFailure)
            assertEquals(plan, db.inspect(file))
            assertTrue(db.transfers().retained().isEmpty())
            sql.execSQL("DROP TRIGGER stop_import")
            db.importMihon(plan, false)
            val after = db.inspect(file)
            val (old, other, new) = after.rows.map { it.local!!.title.id }
            db.links().change(null, TitleGroup(listOf(old, other), cover = other))
            db.importMihon(after, false)
            assertEquals(after, db.inspect(file))
            assertEquals(3, db.transfers().retained().size)
            assertNull(db.sourceBindings().find(17))
            val transfer = db.plan(old, new)
            db.commitTransfer(transfer, emptyMap(), Options(keep = false))
            assertEquals(old, db.transfers().archive().single().id)
            val group = db.links().all().groups().single()
            assertEquals(new, group.primary)
            assertEquals(other, group.cover)
            assertEquals(setOf(new, other), group.members.toSet())
            assertTrue(
                runCatching { db.commitTransfer(transfer, emptyMap(), Options(keep = false)) }
                    .isFailure,
            )
            assertEquals(group, db.links().all().groups().single())
        } finally {
            db.close()
        }
    }
}
