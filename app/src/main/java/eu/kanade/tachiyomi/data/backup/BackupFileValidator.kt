package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.track.TrackManager
import okio.buffer
import okio.gzip
import okio.source
import org.nekomanga.R
import org.nekomanga.mi.backup.BackupSources
import org.nekomanga.mi.backup.Retention
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class BackupFileValidator(private val trackManager: TrackManager = Injekt.get()) {

    /**
     * Checks for critical backup file data.
     *
     * @return List of missing sources or missing trackers.
     * @throws Exception if manga cannot be found.
     */
    suspend fun validate(context: Context, uri: Uri): Results {
        val backupManager = BackupCreator(context)

        val backup =
            try {
                val backupString =
                    context.contentResolver.openInputStream(uri)!!.source().gzip().buffer().use {
                        it.readByteArray()
                    }
                backupManager.parser.decodeFromByteArray(Backup.serializer(), backupString)
            } catch (e: Exception) {
                throw IllegalStateException(e)
            }

        if (backup.backupManga.isEmpty()) {
            throw IllegalStateException(context.getString(R.string.backup_has_no_manga))
        }

        val trackers = backup.backupManga.flatMap { it.tracking }.map { it.syncId }.distinct()

        val accepted =
            if (backup.miSources.isEmpty()) emptyMap()
            else BackupSources.accepted(backupManager.appDatabase, backup)
        val pending =
            if (backup.miRetained.isEmpty()) emptySet()
            else Retention.pending(backupManager.appDatabase, backup)
        val hasSupportedEntries =
            backup.backupManga.any {
                backupManager.sourceManager.isMangadexOrUnset(it.source, it.url) ||
                    (it.source in accepted && it.url.isNotBlank()) ||
                    (it.source to it.url) in pending
            }

        val missingTrackers =
            trackers
                .mapNotNull { trackManager.getService(it) }
                .mapNotNull { service ->
                    if (!service.isLogged()) {
                        context.getString(service.nameRes())
                    } else {
                        null
                    }
                }
                .sorted()

        return Results(missingTrackers, !hasSupportedEntries)
    }

    data class Results(val missingTrackers: List<String>, val missingSupportedEntries: Boolean)
}
