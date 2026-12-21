package org.nekomanga.data.extensions

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.data.notification.Notifications
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.nekomanga.R

@RunWith(AndroidJUnit4::class)
class ExtensionNotificationDeviceTest {
    @Test
    fun postsUpdatesShrinksCountAndCancels() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        assumeTrue(manager.areNotificationsEnabled())
        assumeTrue(
            Notifications.isNotificationChannelEnabled(context, Notifications.CHANNEL_COMMON),
        )
        val tag = "extension-updates-device-test"
        val prefs = context.getSharedPreferences(tag, Context.MODE_PRIVATE)
        val installed =
            listOf("test.one", "test.two").associateWith {
                ExtensionIdentity(it, 106001, "1.6.1", "ab".repeat(32))
            }
        val updates =
            installed.values.map {
                ExtensionUpdate(
                    "test",
                    ExtensionPackage(it.id, it.id, "en", "1.6.2", 106002, "test.apk", it.signer),
                )
            }
        fun matches(count: Int): Boolean {
            val current = manager.activeNotifications.filter { it.tag == tag && it.id == 0 }
            if (count == 0) return current.isEmpty()
            val notification = current.singleOrNull()?.notification ?: return false
            return notification.channelId == Notifications.CHANNEL_COMMON &&
                notification.contentIntent != null &&
                notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ==
                    context.getString(R.string.mi_updates_available, count)
        }
        try {
            for (count in 2 downTo 0) {
                val report = UpdateReport(updates.take(count), emptyList())
                assertTrue(
                    ExtensionUpdateWorker.publishExtensionUpdates(
                        context,
                        prefs,
                        tag,
                        report,
                        installed,
                    ),
                )
                val deadline = SystemClock.elapsedRealtime() + 5000
                while (!matches(count) && SystemClock.elapsedRealtime() < deadline) SystemClock
                    .sleep(100)
                assertTrue("Expected update count $count", matches(count))
            }
        } finally {
            manager.cancel(tag, 0)
            context.deleteSharedPreferences(tag)
        }
    }
}
