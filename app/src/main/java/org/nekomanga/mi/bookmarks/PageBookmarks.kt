package org.nekomanga.mi.bookmarks

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.nekomanga.data.database.entity.MangaEntity

// Chapter rows can disappear and be recreated during a source refresh.
@Entity(
    tableName = "mi_pages",
    primaryKeys = ["owner", "chapterUrl", "page"],
    foreignKeys =
        [
            ForeignKey(
                entity = MangaEntity::class,
                parentColumns = ["id"],
                childColumns = ["owner"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
)
data class PageBookmark(
    val owner: Long,
    val chapterUrl: String,
    val page: Int,
    val created: Long,
    val note: String,
    val preview: ByteArray? = null,
)

internal object BookmarkMigration : Migration(49, 50) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE mi_pages (owner INTEGER NOT NULL, chapterUrl TEXT NOT NULL, page INTEGER NOT NULL, created INTEGER NOT NULL, note TEXT NOT NULL, preview BLOB, PRIMARY KEY(owner,chapterUrl,page), FOREIGN KEY(owner) REFERENCES manga(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}

// Resolve against loaded source pages, before pairing spreads or splitting tall pages.
internal fun ReaderChapter.requestBookmark(index: Int): Boolean {
    if (index !in pages.orEmpty().indices) return false
    requestedPage = index
    return true
}

@Serializable
data class BookmarkBackup(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val chapterUrl: String,
    @ProtoNumber(4) val page: Int,
    @ProtoNumber(5) val created: Long,
    @ProtoNumber(6) val note: String,
) {
    fun restore(owner: Long) =
        if (page >= 0 && chapterUrl.isNotBlank())
            PageBookmark(owner, chapterUrl, page, created, note)
        else null
}

data class BookmarkRow(
    val owner: Long,
    val chapterUrl: String,
    val page: Int,
    val created: Long,
    val note: String,
    val title: String,
    val chapterId: Long?,
    val chapterName: String?,
    val number: Float?,
)

@Dao
interface BookmarkDao {
    @Query("SELECT manga.* FROM manga WHERE id IN (SELECT owner FROM mi_pages)")
    suspend fun owners(): List<MangaEntity>

    @Query(
        "SELECT m.source,m.url,b.chapterUrl,b.page,b.created,b.note FROM mi_pages b JOIN manga m ON m.id=b.owner",
    )
    suspend fun export(): List<BookmarkBackup>

    @Query(
        """SELECT b.owner,b.chapterUrl,b.page,b.created,b.note,m.title,c.id AS chapterId,c.name AS chapterName,c.chapter_number AS number
 FROM mi_pages b JOIN manga m ON m.id=b.owner LEFT JOIN chapters c ON c.id=(SELECT min(id) FROM chapters WHERE manga_id=b.owner AND url=b.chapterUrl)
 WHERE :owner IS NULL OR b.owner=:owner ORDER BY b.created DESC""",
    )
    fun observe(owner: Long?): Flow<List<BookmarkRow>>

    @Query("SELECT note FROM mi_pages WHERE owner=:owner AND chapterUrl=:url AND page=:page")
    fun note(owner: Long, url: String, page: Int): Flow<String?>

    @Query("SELECT preview FROM mi_pages WHERE owner=:owner AND chapterUrl=:url AND page=:page")
    suspend fun preview(owner: Long, url: String, page: Int): ByteArray?

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(bookmark: PageBookmark): Long

    @Query("UPDATE mi_pages SET note=:note WHERE owner=:owner AND chapterUrl=:url AND page=:page")
    suspend fun edit(owner: Long, url: String, page: Int, note: String): Int

    @Query("DELETE FROM mi_pages WHERE owner=:owner AND chapterUrl=:url AND page=:page")
    suspend fun remove(owner: Long, url: String, page: Int): Int
}
