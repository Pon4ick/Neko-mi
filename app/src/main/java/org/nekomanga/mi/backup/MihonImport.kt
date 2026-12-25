package org.nekomanga.mi.backup

import androidx.room.withTransaction
import eu.kanade.tachiyomi.data.database.models.Manga
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.data.database.entity.CategoryEntity
import org.nekomanga.data.database.mapper.toEntity
import org.nekomanga.mi.migration.*

internal data class ImportRow(val incoming: ForeignTitle, val local: Snapshot?) {
    val chapters = local?.chapters.orEmpty().associateBy { it.url }
    val conflicts = incoming.chapters.count { chapters[it.url]?.conflicts(it) == true }
    val trackConflicts =
        incoming.tracks.count { t ->
            local?.tracks.orEmpty().any {
                it.trackServiceId == t.trackServiceId && it.mediaId != t.mediaId
            }
        }
}

internal data class ImportPlan(
    val file: MihonFile,
    val rows: List<ImportRow>,
    val categories: List<CategoryEntity>,
    val missing: Set<Long>,
) {
    val conflicts = rows.sumOf { it.conflicts }
    val tracks = rows.sumOf { it.trackConflicts }
    val unresolved = rows.sumOf { row -> row.incoming.categories.count { it !in file.categories } }
}

internal suspend fun AppDatabase.inspect(file: MihonFile): ImportPlan = withTransaction {
    val dao = transfers()
    val categories = dao.categories()
    val missing =
        file.titles
            .map { it.source }
            .distinct()
            .filter { sourceBindings().find(it) == null }
            .toSet()
    val rows =
        file.titles.mapNotNull { item ->
            currentCoroutineContext().ensureActive()
            val owners = dao.lookup(item.source, item.url)
            if (owners.size > 1) return@mapNotNull null
            val state = owners.singleOrNull()?.let { dao.snapshot(it) }
            if (state != null && state.chapters.distinctBy { it.url }.size != state.chapters.size)
                return@mapNotNull null
            ImportRow(item, state)
        }
    ImportPlan(file, rows, categories, missing)
}

internal suspend fun AppDatabase.importMihon(plan: ImportPlan, replace: Boolean) = withTransaction {
    check(inspect(plan.file) == plan)
    val dao = transfers()
    var order = plan.categories.maxOfOrNull { it.order } ?: 0
    val byName = plan.categories.groupBy { it.name }
    val categories =
        plan.file.categories.toSortedMap().mapValues { (_, name) ->
            val existing = byName[name]
            if (existing == null) {
                check(order < Int.MAX_VALUE)
                dao.insert(CategoryEntity(name = name, order = ++order, flags = 0, mangaOrder = ""))
                    .also { check(it in 1..Int.MAX_VALUE.toLong()) }
                    .toInt()
            } else existing.single().id
        }
    for (row in plan.rows) {
        currentCoroutineContext().ensureActive()
        val item = row.incoming
        val local = row.local
        val id =
            local?.title?.id
                ?: dao.insert(
                    Manga.create(item.url, item.title, item.source)
                        .toEntity()
                        .copy(
                            favorite = item.favorite,
                            dateAdded = item.added,
                            status = item.status,
                            initialized = false,
                        ),
                )
        if (local == null) dao.retain(Retained(id, false))
        dao.addAssociations(id, local, item.categories.mapNotNull { categories[it] }, item.tracks)
        for (chapter in item.chapters) {
            currentCoroutineContext().ensureActive()
            val previous = row.chapters[chapter.url]
            val chapterId =
                if (previous == null) dao.insert(chapter.copy(mangaId = id))
                else {
                    val updated = previous.mergeProgress(chapter, Options(replace = replace))
                    if (updated != previous) dao.update(updated)
                    previous.id
                }
            dao.copyHistory(item.history[chapter.url], local?.history?.get(chapterId), chapterId)
        }
    }
}
