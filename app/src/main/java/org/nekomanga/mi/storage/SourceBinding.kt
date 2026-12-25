package org.nekomanga.mi.storage

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.transaction
import java.util.concurrent.ConcurrentHashMap
import org.nekomanga.mi.backup.SourceBackup

@Entity(tableName = "mi_source_bindings")
data class SourceBinding(@PrimaryKey val id: Long, val sourceKey: String, val name: String)

@Dao
abstract class SourceBindingDao {
    @Query("SELECT * FROM mi_source_bindings WHERE id = :id")
    abstract suspend fun find(id: Long): SourceBinding?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun put(binding: SourceBinding)

    // Call inside the same Room transaction as the title write.
    suspend fun bind(binding: SourceBinding, expected: String? = null) {
        require(SourceBackup(binding.id, binding.sourceKey).valid())
        val current = find(binding.id)
        if (current != null && current.sourceKey != binding.sourceKey) {
            require(
                current.sourceKey == expected &&
                    expected.substringBefore(':') == binding.sourceKey.substringBefore(':'),
            )
        }
        if (current != binding) put(binding)
    }
}

internal object SourceBindings {
    // Synchronous UI labels never open SQLite. Publish only committed rows.
    private val saved = ConcurrentHashMap<Long, SourceBinding>()

    operator fun get(id: Long) = saved[id]

    fun publish(binding: SourceBinding) {
        saved[binding.id] = binding
    }

    val migration =
        object : Migration(46, 47) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS mi_source_bindings (id INTEGER NOT NULL PRIMARY KEY, sourceKey TEXT NOT NULL, name TEXT NOT NULL)",
                )
            }
        }

    class Import(private val prefs: SharedPreferences) : RoomDatabase.Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            val legacy = prefs.all
            val rows = legacy.mapNotNull { (field, value) ->
                if (!field.startsWith("key:")) return@mapNotNull null
                val id = field.substringAfter(':').toLongOrNull() ?: return@mapNotNull null
                val key = value as? String ?: return@mapNotNull null
                if (!SourceBackup(id, key).valid()) return@mapNotNull null
                SourceBinding(id, key, legacy["name:$id"] as? String ?: id.toString())
            }
            if (rows.isNotEmpty())
                db.transaction {
                    rows.forEach { row ->
                        execSQL(
                            "INSERT OR IGNORE INTO mi_source_bindings (id,sourceKey,name) VALUES (?,?,?)",
                            arrayOf<Any>(row.id, row.sourceKey, row.name),
                        )
                    }
                }
            val bindings = mutableMapOf<Long, SourceBinding>()
            db.query("SELECT id,sourceKey,name FROM mi_source_bindings").use { cursor ->
                while (cursor.moveToNext()) {
                    val row =
                        SourceBinding(cursor.getLong(0), cursor.getString(1), cursor.getString(2))
                    bindings[row.id] = row
                }
            }
            saved.clear()
            saved.putAll(bindings)
            // A crash before cleanup only repeats INSERT OR IGNORE on the next open.
            if (rows.isNotEmpty())
                prefs.edit {
                    rows
                        .filter { bindings[it.id]?.sourceKey == it.sourceKey }
                        .forEach { row ->
                            remove("key:${row.id}")
                            remove("name:${row.id}")
                        }
                }
        }
    }
}
