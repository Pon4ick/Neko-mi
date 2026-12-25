package org.nekomanga.mi.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.online.utils.MdUtil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.mi.sources.SourceResolver
import org.nekomanga.mi.storage.SourceBinding

/** A binding identifies a source. It never grants permission to run an APK. */
@Serializable
data class SourceBackup(
    @ProtoNumber(1) @SerialName("id") val id: Long,
    @ProtoNumber(2) @SerialName("key") val key: String,
    @ProtoNumber(3) @SerialName("name") val name: String = "",
) {
    fun valid() =
        id != SourceManager.UNSET_SOURCE &&
            id !in SourceManager.possibleIds &&
            key.matches(Regex("[A-Za-z0-9_.]+:[a-f0-9]{64}:$id"))
}

internal object BackupSources {
    suspend fun export(database: AppDatabase, rows: List<BackupManga>): List<SourceBackup> {
        val ids =
            rows
                .filterNot { SourceResolver.isMangaDex(it.source, it.url) }
                .map { it.source }
                .distinct()
        if (ids.isEmpty()) return emptyList()
        return ids.map { id ->
            val row = requireNotNull(database.sourceBindings().find(id))
            SourceBackup(id, row.sourceKey, row.name).also {
                require(it.valid())
            }
        }
    }

    suspend fun accepted(database: AppDatabase, backup: Backup): Map<Long, SourceBinding> {
        if (backup.miSources.isEmpty()) return emptyMap()
        val ids =
            backup.backupManga.filter { it.url.isNotBlank() }.mapTo(mutableSetOf()) { it.source }
        return backup.miSources
            .groupBy { it.id }
            .mapNotNull { (id, entries) ->
                val entry = entries.singleOrNull()?.takeIf { it.valid() } ?: return@mapNotNull null
                if (id !in ids) return@mapNotNull null
                val current = database.sourceBindings().find(id)
                if (current != null && current.sourceKey != entry.key) return@mapNotNull null
                id to
                    (current ?: SourceBinding(id, entry.key, entry.name.ifBlank { id.toString() }))
            }
            .toMap()
    }

    fun identity(id: Long, url: String): Pair<Long, String> =
        if (SourceResolver.isMangaDex(id, url))
            SourceManager.UNSET_SOURCE to MdUtil.getMangaUUID(url)
        else id to url
}
