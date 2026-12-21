package org.nekomanga.data.extensions

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.data.notification.Notifications
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nekomanga.R

internal class ExtensionUpdateWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val context = applicationContext
            val prefs = preferences(context)
            val options = MiOptions()
            if (!options.automatic.get()) return@withContext Result.success()
            if (options.wifi.get()) {
                val network = context.getSystemService(ConnectivityManager::class.java)
                if (
                    network
                        .getNetworkCapabilities(network.activeNetwork)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true
                )
                    return@withContext Result.retry()
            }
            val urls = prefs.getStringSet("urls", null).orEmpty()
            val installed = ExtensionInstaller(context).installed().associateBy { it.id }
            val report =
                if (installed.isEmpty()) UpdateReport(emptyList(), emptyList())
                else checkExtensionUpdates(urls, installed)
            if (urls != prefs.getStringSet("urls", null).orEmpty())
                return@withContext Result.success()
            if (
                options.notifications.get() &&
                    !publishExtensionUpdates(context, prefs, TAG, report, installed)
            )
                return@withContext Result.failure()
            if (report.failed.isNotEmpty() && runAttemptCount < 2) Result.retry()
            else Result.success()
        }

    companion object {
        private const val TAG = "extension-updates"

        internal fun publishExtensionUpdates(
            context: Context,
            prefs: SharedPreferences,
            tag: String,
            report: UpdateReport,
            installed: Map<String, ExtensionIdentity>,
        ): Boolean {
            val previous = prefs.getStringSet("notified", null).orEmpty()
            val keys = report.notificationKeys(installed, previous)
            val manager = context.getSystemService(NotificationManager::class.java)
            val added = (keys - previous).isNotEmpty()
            if (keys.isEmpty()) {
                manager.cancel(tag, 0)
                prefs.edit { remove("notified") }
            } else if (
                keys != previous &&
                    !added &&
                    manager.activeNotifications.none { it.tag == tag && it.id == 0 }
            ) {
                // Do not reopen a dismissed notification when only the count decreased.
                prefs.edit { putStringSet("notified", keys) }
            } else if (
                keys != previous &&
                    NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                    Notifications.isNotificationChannelEnabled(
                        context,
                        Notifications.CHANNEL_COMMON,
                    )
            ) {
                val intent =
                    context.packageManager.getLaunchIntentForPackage(context.packageName)
                        ?: return false
                val notification =
                    NotificationCompat.Builder(context, Notifications.CHANNEL_COMMON)
                        .setSmallIcon(R.drawable.ic_neko_notification)
                        .setContentTitle(
                            context.getString(R.string.mi_updates_available, keys.size),
                        )
                        .setContentText(context.getString(R.string.mi_update_location))
                        .setContentIntent(
                            PendingIntent.getActivity(
                                context,
                                0,
                                intent,
                                PendingIntent.FLAG_IMMUTABLE,
                            ),
                        )
                        .setOnlyAlertOnce(!added)
                        .setAutoCancel(true)
                        .build()
                try {
                    manager.notify(tag, 0, notification)
                    prefs.edit { putStringSet("notified", keys) }
                } catch (_: SecurityException) {
                    // Android can revoke notification access during a check.
                }
            }
            return true
        }

        private fun preferences(context: Context) =
            context.getSharedPreferences("extension_repositories", Context.MODE_PRIVATE)

        fun schedule(context: Context) {
            val work = WorkManager.getInstance(context)
            val prefs = preferences(context)
            val options = MiOptions()
            val enabled =
                options.automatic.get() && !prefs.getStringSet("urls", null).isNullOrEmpty()
            if (!enabled || !options.notifications.get()) {
                context.getSystemService(NotificationManager::class.java).cancel(TAG, 0)
                prefs.edit { remove("notified") }
            }
            if (!enabled) {
                work.cancelUniqueWork(TAG)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<ExtensionUpdateWorker>(
                        options.hours.get().coerceIn(1, 168).toLong(),
                        TimeUnit.HOURS,
                    )
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                    )
                    .setInitialDelay(1, TimeUnit.HOURS)
                    .build()
            work.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
