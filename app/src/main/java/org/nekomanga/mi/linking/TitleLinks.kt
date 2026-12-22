package org.nekomanga.mi.linking

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import org.nekomanga.data.database.entity.MangaEntity

@Entity(
    tableName = "mi_links",
    indices = [Index("groupKey")],
    foreignKeys =
        [
            ForeignKey(
                entity = MangaEntity::class,
                parentColumns = ["id"],
                childColumns = ["member"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
)
data class LinkRow(
    @PrimaryKey val member: Long,
    val groupKey: String,
    val main: Boolean,
    val artwork: Boolean,
    val details: Boolean,
)

data class TitleGroup(
    val members: List<Long>,
    val primary: Long = members.first(),
    val cover: Long = primary,
    val metadata: Long = primary,
    val key: String = UUID.randomUUID().toString(),
) {
    init {
        require(
            members.distinct() == members && listOf(primary, cover, metadata).all { it in members },
        )
    }

    fun remove(id: Long): TitleGroup? {
        val left = members - id
        if (left.size < 2) return null
        val next = primary.takeIf { it in left } ?: left.first()
        return TitleGroup(
            left,
            next,
            cover.takeIf { it in left } ?: next,
            metadata.takeIf { it in left } ?: next,
            key,
        )
    }

    fun rows() = members.map { LinkRow(it, key, it == primary, it == cover, it == metadata) }
}

internal fun List<LinkRow>.groups(): List<TitleGroup> = groupBy {
    it.groupKey
}
    .mapNotNull { (key, rows) ->
        if (rows.size < 2) return@mapNotNull null
        val ids = rows.map { it.member }
        val main = rows.firstOrNull { it.main }?.member ?: ids.first()
        TitleGroup(
            ids,
            main,
            rows.firstOrNull { it.artwork }?.member ?: main,
            rows.firstOrNull { it.details }?.member ?: main,
            key,
        )
    }

@Dao
abstract class LinkDao {
    @Query("SELECT * FROM mi_links ORDER BY member") abstract fun observe(): Flow<List<LinkRow>>

    @Query("SELECT * FROM mi_links ORDER BY member") abstract suspend fun all(): List<LinkRow>

    @Query("DELETE FROM mi_links WHERE groupKey=:key")
    protected abstract suspend fun clear(key: String)

    @Query(
        "DELETE FROM mi_links WHERE groupKey IN (SELECT groupKey FROM mi_links GROUP BY groupKey HAVING count(*)=1)",
    )
    protected abstract suspend fun prune()

    @Insert protected abstract suspend fun insert(rows: List<LinkRow>)

    @Transaction
    open suspend fun change(before: TitleGroup?, after: TitleGroup?) {
        prune()
        if (before != null) {
            check(all().groups().singleOrNull { it.key == before.key } == before)
            clear(before.key)
        }
        if (after != null) {
            require(after.members.size >= 2)
            insert(after.rows())
        }
    }

    @Query(
        "UPDATE manga SET favorite=1, date_added=CASE WHEN COALESCE(date_added,0)=0 THEN :now ELSE date_added END WHERE favorite=0 AND id IN (:ids)",
    )
    protected abstract suspend fun keepInLibrary(ids: List<Long>, now: Long)

    @Transaction
    open suspend fun applySelection(before: TitleGroup?, draft: TitleGroup) {
        require(before != null || draft.members.size >= 2)
        change(before, draft.takeIf { it.members.size >= 2 })
        // Both sides of a split must remain visible, including titles selected in Browse.
        keepInLibrary(
            (before?.members.orEmpty() + draft.members).distinct(),
            System.currentTimeMillis(),
        )
    }

    @Transaction
    open suspend fun restore(groups: List<TitleGroup>) {
        prune()
        val taken = all().mapTo(mutableSetOf()) { it.member }
        for (group in groups) if (group.members.none { it in taken }) {
            insert(group.rows())
            taken.addAll(group.members)
        }
    }
}

internal object LinkMigration : Migration(47, 48) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE mi_links (member INTEGER NOT NULL PRIMARY KEY, groupKey TEXT NOT NULL, main INTEGER NOT NULL, artwork INTEGER NOT NULL, details INTEGER NOT NULL, FOREIGN KEY(member) REFERENCES manga(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX index_mi_links_groupKey ON mi_links(groupKey)")
    }
}
