package org.nekomanga.mi.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.source.SourceManager
import io.mockk.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.mi.storage.SourceBinding

class SourceBackupTest {
    @Test
    fun `extension titles retain exact paths and legacy MangaDex retains its language`() {
        val dex = SourceManager.getId("ru")
        val rows =
            listOf(
                BackupManga(17, "/title/a", "A"),
                BackupManga(17, "/manga/a", "B"),
                BackupManga(dex, "/manga/a", "C"),
            )
        val wire = ProtoBuf.encodeToByteArray(Backup.serializer(), Backup(rows))
        val restored =
            ProtoBuf.decodeFromByteArray(Backup.serializer(), wire).backupManga.map {
                it.getMangaImpl()
            }
        assertEquals(3, restored.toSet().size)
        assertEquals(
            rows.map { it.source to it.url },
            restored.map { BackupManga.copyFrom(it) }.map { it.source to it.url },
        )
    }

    @Test
    fun `binding conflicts and duplicates cannot replace local identity`() = runBlocking {
        val db = mockk<AppDatabase>(relaxed = true)
        val binding = SourceBinding(17, "org.example:${"a".repeat(64)}:17", "A")
        coEvery { db.sourceBindings().find(17) } returns binding
        val rows = listOf(BackupManga(17, "/title/a", "A"))
        val source = BackupSources.export(db, rows).single()
        suspend fun accepted(vararg refs: SourceBackup) =
            BackupSources.accepted(db, Backup(rows, miSources = refs.toList()))
        assertEquals(binding, accepted(source)[17L])
        assertTrue(accepted(source, source).isEmpty())
        assertTrue(accepted(source.copy(key = "org.example:${"b".repeat(64)}:17")).isEmpty())
    }

    @Serializable
    private data class Original(
        @ProtoNumber(1) val manga: List<BackupManga>,
        @ProtoNumber(2) val categories: List<BackupCategory> = emptyList(),
    )

    @Test
    fun `original envelope reads and writes identical shared bytes`() {
        val rows = listOf(BackupManga(SourceManager.getId("en"), "/manga/abc", "Title"))
        val original = ProtoBuf.encodeToByteArray(Original.serializer(), Original(rows))
        val decoded = ProtoBuf.decodeFromByteArray(Backup.serializer(), original)
        assertTrue(decoded.miSources.isEmpty())
        val exported = ProtoBuf.encodeToByteArray(Backup.serializer(), decoded)
        assertArrayEquals(original, exported)
        assertEquals(rows, ProtoBuf.decodeFromByteArray(Original.serializer(), exported).manga)
    }

    @Test
    fun `source references round trip without claiming legacy IDs`() {
        val ref = SourceBackup(17L, "org.example:${"a".repeat(64)}:17", "Example")
        val backup = Backup(listOf(BackupManga(17L, "/title/a")), miSources = listOf(ref))
        val bytes = ProtoBuf.encodeToByteArray(Backup.serializer(), backup)
        assertEquals(backup, ProtoBuf.decodeFromByteArray(Backup.serializer(), bytes))
        assertTrue(ref.valid())
        val dex = SourceManager.getId("en")
        assertFalse(SourceBackup(dex, "org.example:${"a".repeat(64)}:$dex").valid())
        assertFalse(ref.copy(id = 18L).valid())
    }
}
