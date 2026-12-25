package org.nekomanga.mi.migration

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.nekomanga.data.database.entity.*

@Entity(
    tableName = "mi_retained",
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
data class Retained(@PrimaryKey val owner: Long, val archived: Boolean)

internal object TransferMigration : Migration(48, 49) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE mi_retained (owner INTEGER NOT NULL PRIMARY KEY, archived INTEGER NOT NULL, FOREIGN KEY(owner) REFERENCES manga(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}

@Dao
interface TransferDao {
    @Query("SELECT manga.* FROM manga JOIN mi_retained ON owner=manga.id")
    suspend fun retained(): List<MangaEntity>

    @Query(
        "SELECT manga.* FROM manga JOIN mi_retained ON owner=manga.id WHERE archived=1 AND favorite=0 ORDER BY title",
    )
    suspend fun archive(): List<MangaEntity>

    @Query("SELECT * FROM manga WHERE url=:url AND source=:source")
    suspend fun lookup(source: Long, url: String): List<MangaEntity>

    @Query("SELECT * FROM chapters WHERE manga_id=:id ORDER BY id")
    suspend fun chapters(id: Long): List<ChapterEntity>

    @Query(
        "SELECT * FROM history WHERE chapter_id IN (SELECT id FROM chapters WHERE manga_id=:id) ORDER BY id",
    )
    suspend fun history(id: Long): List<HistoryEntity>

    @Query("SELECT * FROM track WHERE manga_id=:id ORDER BY id")
    suspend fun tracks(id: Long): List<TrackEntity>

    @Query("SELECT category_id FROM manga_categories WHERE manga_id=:id ORDER BY category_id")
    suspend fun categories(id: Long): List<Int>

    @Query("SELECT * FROM categories ORDER BY sort,id")
    suspend fun categories(): List<CategoryEntity>

    @Upsert suspend fun retain(row: Retained)

    @Insert suspend fun insert(row: MangaEntity): Long

    @Insert suspend fun insert(row: ChapterEntity): Long

    @Insert suspend fun insert(row: HistoryEntity)

    @Insert suspend fun insert(row: TrackEntity)

    @Insert suspend fun insert(row: CategoryEntity): Long

    @Insert suspend fun insert(row: MangaCategoryEntity)

    @Update suspend fun update(row: MangaEntity)

    @Update suspend fun update(row: ChapterEntity)

    @Update suspend fun update(row: HistoryEntity)
}
