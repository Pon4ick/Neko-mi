package eu.kanade.tachiyomi.data.backup.models

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.nekomanga.mi.backup.Retention
import org.nekomanga.mi.backup.SourceBackup
import org.nekomanga.mi.bookmarks.BookmarkBackup
import org.nekomanga.mi.linking.LinkBackup

@Serializable
data class Backup(
    @ProtoNumber(1) val backupManga: List<BackupManga>,
    @ProtoNumber(2) var backupCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(10001) val miSources: List<SourceBackup> = emptyList(),
    @ProtoNumber(10002) val miLinks: List<LinkBackup> = emptyList(),
    @ProtoNumber(10003) val miRetained: List<Retention> = emptyList(),
    @ProtoNumber(10004) val miPages: List<BookmarkBackup> = emptyList(),
) {
    companion object {
        val filenameRegex =
            """(neko|tachiyomi)?_\d+-\d+-\d+_\d+-\d+\.(tachibk|proto\.gz)""".toRegex()

        fun getBackupFilename(): String {
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.getDefault()).format(Date())
            return "neko_$date.tachibk"
        }
    }
}
