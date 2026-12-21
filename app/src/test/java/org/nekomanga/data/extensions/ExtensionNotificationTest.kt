package org.nekomanga.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionNotificationTest {
    private val current = ExtensionIdentity("example.one", 106001, "1.6.1", "ab".repeat(32))
    private val installed = mapOf(current.id to current)
    private val next =
        ExtensionPackage("One", current.id, "ru", "1.6.2", 106002, "one.apk", current.signer)
    private val report = UpdateReport(listOf(ExtensionUpdate("first", next)), emptyList())
    private val partial = UpdateReport(emptyList(), listOf("second"))
    private val previous = report.notificationKeys(installed, emptySet())

    @Test
    fun keepsOnlyPendingUpdatesDuringOutages() {
        assertEquals(1, previous.size)
        assertEquals(previous, partial.notificationKeys(installed, previous))
        for (replacement in
            listOf(current.copy(code = next.code), current.copy(signer = "different"))) {
            assertTrue(
                partial.notificationKeys(mapOf(current.id to replacement), previous).isEmpty(),
            )
        }
        assertTrue(partial.notificationKeys(emptyMap(), previous).isEmpty())
        assertTrue(
            UpdateReport(emptyList(), emptyList()).notificationKeys(installed, previous).isEmpty(),
        )
    }

    @Test
    fun keepsOneVersionAcrossPartialChecksAndDropsStaleKeysAfterRecovery() {
        val newer =
            report.copy(updates = listOf(ExtensionUpdate("second", next.copy(code = 106003))))
        val keys = newer.notificationKeys(installed, previous)
        assertEquals(keys, report.copy(failed = listOf("second")).notificationKeys(installed, keys))
        assertEquals(previous, report.notificationKeys(installed, keys))
    }
}
