package org.nekomanga.mi.backup

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AutomaticBackupsTest {
    private val files = listOf("03", "02", "06", "01", "04", "05")

    @Test
    fun failedValidationKeepsEveryPreviousFile() {
        assertThrows(IOException::class.java) {
            rotateBackups(files, "07", { it }, { error("deleted $it") }, {}) {
                throw IOException("Invalid archive")
            }
        }
    }

    @Test
    fun sameMinuteCannotOverwriteExistingFile() {
        assertThrows(IllegalStateException::class.java) {
            rotateBackups(files, "06", { it }, { throw AssertionError() }, {}) {
                throw AssertionError()
            }
        }
    }

    @Test
    fun cleanupFailureKeepsValidatedBackupAndOnlyTargetsOldest() {
        val events = mutableListOf<String>()
        val result =
            rotateBackups(
                files,
                "07",
                { it },
                {
                    events.add(it)
                    throw IOException("Storage unavailable")
                },
                { events.add("warning") },
            ) {
                events.add("validated")
                "new-uri"
            }
        assertEquals("new-uri", result)
        assertEquals(listOf("validated", "01", "warning"), events)
    }
}
