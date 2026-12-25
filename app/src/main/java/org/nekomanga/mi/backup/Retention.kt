package org.nekomanga.mi.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.mi.sources.SourceResolver

@Serializable
data class Retention(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val archived: Boolean,
    @ProtoNumber(4) val unbound: Boolean,
) {
    internal companion object {
        suspend fun pending(db: AppDatabase, backup: Backup): Set<Pair<Long, String>> {
            val ids = backup.miSources.map { it.id }.toSet()
            val missing = mutableSetOf<Pair<Long, String>>()
            for (row in backup.miRetained) {
                if (
                    row.unbound &&
                        row.source > 0 &&
                        row.url.isNotBlank() &&
                        row.source !in ids &&
                        !SourceResolver.isMangaDex(row.source, row.url) &&
                        db.sourceBindings().find(row.source) == null
                )
                    missing.add(row.source to row.url)
            }
            return missing
        }
    }
}
