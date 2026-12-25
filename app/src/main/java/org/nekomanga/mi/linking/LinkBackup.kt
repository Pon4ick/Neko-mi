package org.nekomanga.mi.linking

import eu.kanade.tachiyomi.data.database.models.Manga
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.nekomanga.mi.backup.BackupSources

@Serializable
data class LinkMember(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val main: Boolean = false,
    @ProtoNumber(4) val artwork: Boolean = false,
    @ProtoNumber(5) val details: Boolean = false,
)

@Serializable
data class LinkBackup(@ProtoNumber(1) val entries: List<LinkMember> = emptyList()) {
    internal fun resolve(restored: Map<Pair<Long, String>, Long>): TitleGroup? {
        val rows = entries.mapNotNull { entry ->
            val id =
                restored[BackupSources.identity(entry.source, entry.url)] ?: return@mapNotNull null
            LinkRow(id, "", entry.main, entry.artwork, entry.details)
        }
        if (
            rows.distinctBy { it.member }.size != rows.size ||
                rows.count { it.main } > 1 ||
                rows.count { it.artwork } > 1 ||
                rows.count { it.details } > 1
        )
            return null
        val group = rows.groups().singleOrNull() ?: return null
        return TitleGroup(group.members, group.primary, group.cover, group.metadata)
    }

    companion object {
        internal fun export(links: List<LinkRow>, titles: List<Manga>): List<LinkBackup> {
            val indexed = titles.associateBy { it.id }
            return links.groups().mapNotNull { group ->
                val entries =
                    group.rows().mapNotNull { row ->
                        indexed[row.member]?.let {
                            LinkMember(it.source, it.url, row.main, row.artwork, row.details)
                        }
                    }
                if (entries.size >= 2) LinkBackup(entries) else null
            }
        }
    }
}
