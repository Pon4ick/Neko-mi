package org.nekomanga.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterAccessTest {
    @Test
    fun emptyGuestListKeepsDownloadsAndLoginWithoutEnumeratingHistory() {
        val guest = ChapterAccess.fromList(SourceError.WebLogin, true) { error("Unexpected scan") }
        assertEquals(SourceError.WebLogin, guest.login)
        assertFalse(guest.allows(1, false))
        assertTrue(guest.allows(1, true))
    }

    @Test
    fun partialListPreservesPublicAndOfflineChaptersUntilSignIn() {
        val guest = ChapterAccess.fromList(SourceError.SignIn, false) { setOf(2L, 3L) }
        assertTrue(guest.allows(1, false))
        assertTrue(guest.allows(2, true))
        assertFalse(guest.allows(3, false))
        val signedIn = ChapterAccess.fromList(SourceError.Other, false) { emptySet() }
        assertTrue(signedIn.allows(3, false))
        assertNull(signedIn.login)
    }

    @Test
    fun networkErrorsAndChallengesDoNotRevokeAccess() {
        for (error in listOf(SourceError.Other, SourceError.Restricted, SourceError.Challenge)) {
            assertNull(ChapterAccess.denied(error))
        }
    }
}
