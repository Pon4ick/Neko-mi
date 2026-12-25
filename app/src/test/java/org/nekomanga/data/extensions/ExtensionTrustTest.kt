package org.nekomanga.data.extensions

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionTrustTest {
    private val approved = ExtensionIdentity("org.example.one", 106002, "1.6.2", "ab".repeat(32))

    @Test
    fun verifiesInstalledPackageBeforePrompting() {
        val update = approved.copy(code = approved.code + 1)
        val key = update.installKey
        assertEquals(
            InstallOutcome.NeedsTrust,
            installOutcome(key, null, Activity.RESULT_OK, update, false),
        )
        assertEquals(
            InstallOutcome.Installed,
            installOutcome(key, approved.installKey, Activity.RESULT_OK, update, true),
        )
        assertEquals(
            InstallOutcome.Cancelled,
            installOutcome(key, approved.installKey, Activity.RESULT_CANCELED, approved, true),
        )
        assertEquals(
            InstallOutcome.Cancelled,
            installOutcome(key, key, Activity.RESULT_CANCELED, update, false),
        )
        assertEquals(
            InstallOutcome.Failed,
            installOutcome(key, null, Activity.RESULT_OK, update.copy(signer = "different"), false),
        )
        assertEquals(
            InstallOutcome.Failed,
            installOutcome(key, null, Activity.RESULT_OK, null, false),
        )
    }

    @Test
    fun grantsOnlyExplicitConsentForTheConfirmedInstallation() {
        val entry = approved.copy(firstInstallTime = 123)
        fun outcome(
            installed: ExtensionIdentity,
            result: Int = Activity.RESULT_OK,
            consent: Boolean = true,
        ) =
            installOutcome(
                entry.installKey,
                null,
                result,
                installed,
                trusted = false,
                allowRun = consent,
            )
        assertEquals(InstallOutcome.Enable, outcome(entry))
        assertEquals(InstallOutcome.NeedsTrust, outcome(entry, consent = false))
        assertEquals(InstallOutcome.NeedsTrust, outcome(entry, Activity.RESULT_CANCELED))
        assertEquals(InstallOutcome.NeedsTrust, outcome(approved))
        assertEquals(InstallOutcome.Failed, outcome(entry.copy(signer = "different")))
        assertEquals(InstallOutcome.Failed, outcome(entry.copy(code = entry.code + 1)))
        assertEquals(InstallOutcome.Failed, outcome(entry.copy(id = "other")))
    }

    @Test
    fun filtersUpdatesAcrossRepositories() {
        val pkg =
            ExtensionPackage("One", approved.id, "ru", "1.6.4", 106004, "one.apk", approved.signer)
        val best = ExtensionUpdate("second", pkg)
        val installed = mapOf(approved.id to approved)
        val invalid =
            listOf(
                    pkg.copy(code = approved.code),
                    pkg.copy(id = "other"),
                    pkg.copy(code = 106005, signer = "bad"),
                )
                .map { ExtensionUpdate("first", it) }
        assertTrue(availableUpdates(installed, invalid).isEmpty())
        assertEquals(
            listOf(best),
            availableUpdates(
                installed,
                invalid + ExtensionUpdate("first", pkg.copy(code = 106003, signer = null)) + best,
            ),
        )
    }

    @Test
    fun sourceOptionsSurviveUpdatesButDoNotCrossSignersOrSources() {
        assertEquals(approved.sourceKey(1), approved.copy(code = 106003).sourceKey(1))
        assertNotEquals(approved.sourceKey(1), approved.sourceKey(2))
        assertNotEquals(approved.sourceKey(1), approved.copy(signer = "other").sourceKey(1))
    }

    @Test
    fun onlySamePackageAndSignerCanUpdate() {
        val grant = approved.installKey
        val installed = approved.copy(firstInstallTime = 100)
        assertTrue(installed.copy(code = 106003).acceptsTrust(installed.trustKey))
        assertFalse(installed.copy(firstInstallTime = 101).acceptsTrust(installed.trustKey))
        assertFalse(installed.acceptsTrust(grant))
        assertTrue(approved.acceptsGrant(grant))
        assertTrue(approved.copy(code = 106003, version = "1.6.3").acceptsGrant(grant))
        assertFalse(approved.copy(id = "org.example.two").acceptsGrant(grant))
        assertFalse(approved.copy(signer = "ef".repeat(32)).acceptsGrant(grant))
        assertFalse(approved.copy(code = 106001).acceptsGrant(grant))
    }

    @Test
    fun missingOrCorruptGrantRequiresConfirmation() {
        assertFalse(approved.acceptsGrant(null))
        assertFalse(approved.acceptsGrant(approved.signer))
        assertFalse(approved.acceptsGrant("${approved.id}:invalid:${approved.signer}"))
        assertFalse(approved.acceptsGrant("${approved.id}:0:${approved.signer}"))
    }
}
