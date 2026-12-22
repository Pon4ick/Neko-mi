package org.nekomanga.mi.migration

import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.nekomanga.constants.MdConstants
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.entity.*
import org.nekomanga.mi.backup.BackupSources
import org.nekomanga.mi.backup.supportedServices
import org.nekomanga.mi.linking.TitleGroup
import org.nekomanga.mi.linking.groups

internal data class Snapshot(
    val title: MangaEntity,
    val chapters: List<ChapterEntity>,
    val history: Map<Long, HistoryEntity>,
    val categories: List<Int>,
    val tracks: List<TrackEntity>,
)

internal suspend fun TransferDao.snapshot(title: MangaEntity) =
    Snapshot(
        title,
        chapters(title.id),
        history(title.id).associateBy { it.chapterId },
        categories(title.id),
        tracks(title.id),
    )

internal data class Transfer(val from: Snapshot, val to: Snapshot, val group: TitleGroup?) {
    val affected =
        from.chapters.filter {
            it.read || it.bookmark || it.lastPageRead > 0 || it.id in from.history
        }
    val blocked = to.chapters.count { it.lockedForMigration() }
    val suggestions = matches(affected, to.chapters)
    val destinations = to.chapters.associateBy { it.id }
}

internal data class Options(
    val keep: Boolean = true,
    val progress: Boolean = true,
    val bookmarks: Boolean = true,
    val history: Boolean = true,
    val categories: Boolean = true,
    val status: Boolean = true,
    val trackers: Boolean = true,
    val links: Boolean = true,
    val replace: Boolean = false,
)

// Mirror the lock shown by ChapterRow. This is not a network availability check.
internal fun ChapterEntity.lockedForMigration() =
    isUnavailable || scanlator in MdConstants.UnsupportedOfficialGroupList

// A release signature only suggests a pairing. The user confirms the complete plan.
internal fun matches(source: List<ChapterEntity>, target: List<ChapterEntity>): Map<Long, Long> {
    fun signature(c: ChapterEntity): List<Any>? {
        if (
            c.chapterNumber < 0 ||
                c.scanlator.isNullOrBlank() ||
                c.name.isBlank() ||
                c.language.isNullOrBlank()
        )
            return null
        return listOf(c.chapterNumber, c.vol, c.name, c.scanlator, c.language)
    }
    val candidates = target.groupBy(::signature)
    return source
        .groupBy(::signature)
        .mapNotNull { (key, rows) ->
            if (key == null || rows.size != 1) null
            else
                candidates[key]
                    ?.singleOrNull()
                    ?.takeUnless { it.lockedForMigration() }
                    ?.let { rows.single().id to it.id }
        }
        .toMap()
}

internal fun TitleGroup.migrate(old: Long, new: Long, keep: Boolean): TitleGroup {
    require(old in members && new !in members)
    fun role(id: Long) = if (!keep && id == old) new else id
    return copy(
        members = if (keep) members + new else members.map(::role),
        primary = role(primary),
        cover = role(cover),
        metadata = role(metadata),
    )
}

internal suspend fun AppDatabase.plan(old: Long, new: Long): Transfer = withTransaction {
    val from = requireNotNull(mangaDao().getMangaById(old))
    val to = requireNotNull(mangaDao().getMangaById(new))
    require(
        from.favorite &&
            BackupSources.identity(from.source, from.url).first !=
                BackupSources.identity(to.source, to.url).first &&
            transfers().lookup(to.source, to.url).size == 1,
    )
    val groups = links().all().groups()
    require(groups.none { new in it.members })
    Transfer(
        transfers().snapshot(from),
        transfers().snapshot(to),
        groups.singleOrNull { old in it.members },
    )
}

internal fun ChapterEntity.conflicts(other: ChapterEntity) =
    (read || lastPageRead > 0) &&
        (other.read || other.lastPageRead > 0) &&
        (read != other.read || lastPageRead != other.lastPageRead)

internal fun ChapterEntity.mergeProgress(other: ChapterEntity, options: Options): ChapterEntity {
    val use =
        options.progress &&
            (other.read || other.lastPageRead > 0) &&
            (!conflicts(other) || options.replace)
    return copy(
        read = if (use) other.read else read,
        bookmark = bookmark || (options.bookmarks && other.bookmark),
        lastPageRead = if (use) other.lastPageRead else lastPageRead,
        pagesLeft = if (use && lastPageRead != other.lastPageRead) other.pagesLeft else pagesLeft,
    )
}

internal suspend fun TransferDao.copyHistory(
    incoming: HistoryEntity?,
    existing: HistoryEntity?,
    id: Long,
) {
    if (incoming == null) return
    if (existing == null) insert(incoming.copy(id = 0, chapterId = id))
    else {
        val merged =
            existing.copy(
                lastRead = maxOf(existing.lastRead, incoming.lastRead),
                timeRead = maxOf(existing.timeRead, incoming.timeRead),
            )
        if (merged != existing) update(merged)
    }
}

internal suspend fun TransferDao.addAssociations(
    id: Long,
    existing: Snapshot?,
    categories: List<Int>,
    tracks: List<TrackEntity>,
) {
    for (category in categories.distinct() - existing?.categories.orEmpty().toSet()) insert(
        MangaCategoryEntity(mangaId = id, categoryId = category),
    )
    for (track in tracks.groupBy { it.trackServiceId }.values.mapNotNull { it.singleOrNull() }) if (
        track.trackServiceId in supportedServices &&
            existing?.tracks.orEmpty().none { it.trackServiceId == track.trackServiceId }
    )
        insert(track.copy(id = 0, mangaId = id))
}

internal suspend fun AppDatabase.commitTransfer(
    preview: Transfer,
    pairs: Map<Long, Long>,
    options: Options,
) = withTransaction {
    val (from, to, group) = preview
    val old = from.title.id
    val new = to.title.id
    check(plan(old, new) == preview)
    require(
        pairs.values.distinct().size == pairs.size &&
            preview.affected.map { it.id }.toSet().containsAll(pairs.keys),
    )
    val dao = transfers()
    for (chapter in preview.affected) {
        currentCoroutineContext().ensureActive()
        val target = preview.destinations.getValue(pairs[chapter.id] ?: continue)
        val updated = target.mergeProgress(chapter, options)
        if (updated != target) dao.update(updated)
        if (options.history)
            dao.copyHistory(from.history[chapter.id], to.history[target.id], target.id)
    }
    dao.addAssociations(
        new,
        to,
        if (options.categories) from.categories else emptyList(),
        if (options.trackers) from.tracks else emptyList(),
    )
    dao.update(
        to.title.copy(
            favorite = true,
            dateAdded =
                to.title.dateAdded?.takeIf { it > 0 }
                    ?: from.title.dateAdded
                    ?: System.currentTimeMillis(),
            followStatus =
                if (options.status && (!to.title.favorite || options.replace))
                    from.title.followStatus
                else to.title.followStatus,
        ),
    )
    if (group != null) {
        require(options.keep || options.links)
        if (options.links) links().change(group, group.migrate(old, new, options.keep))
    }
    if (!options.keep) {
        dao.retain(Retained(old, true))
        dao.update(from.title.copy(favorite = false))
    }
}
