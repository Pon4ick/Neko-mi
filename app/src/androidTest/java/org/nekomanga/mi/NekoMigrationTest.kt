package org.nekomanga.mi

import android.webkit.WebView
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import eu.kanade.tachiyomi.source.SourceManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.nekomanga.data.database.migration.DatabaseMigrations
import org.nekomanga.mi.linking.LinkMigration
import org.nekomanga.mi.sources.SourceProfiles
import org.nekomanga.mi.storage.SourceBindings

class NekoMigrationTest {
    @Test
    fun sameOriginCookiesStayInTheirSourceProfile() {
        assumeTrue(SourceProfiles.supported())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val url = "https://example.invalid/".toHttpUrl()
        val first = SourceProfiles.jar("mi_test_a")
        val second = SourceProfiles.jar("mi_test_b")
        val applied = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val view = WebView(instrumentation.targetContext)
            SourceProfiles.attach(view, "mi_test_a")
            WebViewCompat.getProfile(view).cookieManager.setCookie(
                url.toString(),
                "probe=one; Secure; Path=/",
            ) {
                applied.countDown()
            }
            view.destroy()
        }
        try {
            assertTrue(applied.await(5, TimeUnit.SECONDS))
            assertEquals("one", first.loadForRequest(url).single { it.name == "probe" }.value)
            assertFalse(second.loadForRequest(url).any { it.name == "probe" })
        } finally {
            first.remove(url, listOf("probe"))
        }
    }

    @Test
    fun legacyOwnershipAndProgressSurviveRoomMigration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config =
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(45) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE mangas (_id, source, url, artist, author, description, genre, title, status, thumbnail_url, favorite, last_update, next_update, date_added, initialized, viewer, chapter_flags, lang_flag, follow_status, anilist_id, kitsu_id, my_anime_list_id, manga_updates_id, anime_planet_id, other_urls, scanlator_filter_flag, missing_chapters, rating, users, thread_id, replies_count, merge_manga_url, manga_last_volume, manga_last_chapter, merge_manga_image_url, alt_titles, user_cover, user_title, language_filter_flag, dynamic_cover)",
                            )
                            db.execSQL(
                                "CREATE TABLE chapters (_id, manga_id, url, name, chapter_txt, chapter_title, vol, scanlator, uploader, unavailable, read, bookmark, last_page_read, pages_left, chapter_number, source_order, smart_order, date_fetch, date_upload, mangadex_chapter_id, language)",
                            )
                            db.execSQL(
                                "CREATE TABLE history (history_id, history_chapter_id, history_last_read, history_time_read)",
                            )
                            db.execSQL(
                                "INSERT INTO mangas (_id,source,url,title,favorite) VALUES (7,${SourceManager.getId("en")},'/title/a','A',1),(8,-1,'/title/b','B',1)",
                            )
                            db.execSQL(
                                "INSERT INTO chapters (_id,manga_id,url,bookmark,last_page_read) VALUES (21,7,'/chapter/a',1,12)",
                            )
                            db.execSQL("INSERT INTO history VALUES (31,21,123456,42)")
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = error("Unexpected upgrade")
                    },
                )
                .build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            DatabaseMigrations.MIGRATION_45_46.migrate(db)
            SourceBindings.migration.migrate(db)
            LinkMigration.migrate(db)
            db.execSQL("INSERT INTO mi_links VALUES (7,'group',1,0,1),(8,'group',0,1,0)")
            db.query("SELECT member FROM mi_links WHERE artwork=1").use {
                assertTrue(it.moveToFirst())
                assertEquals(8L, it.getLong(0))
            }
            db.execSQL("DELETE FROM mi_links")
            val prefs = context.getSharedPreferences("migration_test_only", 0)
            val key = "org.example:${"a".repeat(64)}:77"
            prefs
                .edit()
                .putString("key:77", key)
                .putString("name:77", "Source")
                .putString("language", "ru")
                .apply()
            val importer = SourceBindings.Import(prefs)
            importer.onOpen(db)
            assertFalse(prefs.contains("key:77"))
            assertEquals("ru", prefs.getString("language", null))
            prefs.edit().putString("key:77", "org.example:${"b".repeat(64)}:77").apply()
            importer.onOpen(db)
            db.query("SELECT sourceKey,name FROM mi_source_bindings WHERE id=77").use {
                assertTrue(it.moveToFirst())
                assertEquals(key, it.getString(0))
                assertEquals("Source", it.getString(1))
                assertFalse(it.moveToNext())
            }
            prefs.edit().clear().apply()
            db.query(
                    "SELECT m.source, c.bookmark, c.last_page_read, h.time_read FROM manga m JOIN chapters c ON m.id=c.manga_id JOIN history h ON h.chapter_id=c.id WHERE m.id=7 AND m.favorite=1 AND h.id=31",
                )
                .use {
                    assertTrue(it.moveToFirst())
                    assertEquals(SourceManager.getId("en"), it.getLong(0))
                    assertEquals(1, it.getInt(1))
                    assertEquals(12, it.getInt(2))
                    assertEquals(42, it.getInt(3))
                }
            db.query("SELECT source FROM manga WHERE id=8").use {
                assertTrue(it.moveToFirst())
                assertEquals(-1L, it.getLong(0))
            }
            db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        }
    }
}
