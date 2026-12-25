package eu.kanade.tachiyomi.data.updater

import android.app.Application
import android.content.Context
import android.os.Build
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.withIOContext
import java.util.Date
import java.util.concurrent.TimeUnit
import org.nekomanga.BuildConfig
import org.nekomanga.R
import org.nekomanga.mi.updates.PACKAGE
import org.nekomanga.mi.updates.PublicReleases
import org.nekomanga.mi.updates.UpdateFailure
import org.nekomanga.mi.updates.UpdateFeed
import org.nekomanga.mi.updates.updateChannel
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

class AppUpdateChecker {

    private val networkService: NetworkHelper by injectLazy()
    private val preferences: PreferencesHelper by injectLazy()

    private val context: Context by lazy { Injekt.get<Application>().applicationContext }

    suspend fun checkForUpdate(
        isUserPrompt: Boolean = false,
        doExtrasAfterNewUpdate: Boolean = true,
    ): AppUpdateResult {
        if (!BuildConfig.INCLUDE_UPDATER || BuildConfig.APPLICATION_ID != PACKAGE)
            return AppUpdateResult.CantCheckForUpdate(
                context.getString(R.string.mi_updates_disabled),
            )
        // Limit checks to once a day at most
        if (
            !isUserPrompt &&
                Date().time < preferences.lastAppCheck().get() + TimeUnit.DAYS.toMillis(1)
        ) {
            return AppUpdateResult.NoNewUpdate
        }

        return withIOContext {
            val channel = preferences.updateChannel().get()
            val release =
                try {
                    UpdateFeed.latest(networkService.client, channel, BuildConfig.VERSION_CODE)
                } catch (failure: UpdateFailure) {
                    return@withIOContext AppUpdateResult.CantCheckForUpdate(
                        context.getString(failure.messageId),
                    )
                }
            if (channel != preferences.updateChannel().get())
                return@withIOContext AppUpdateResult.CantCheckForUpdate(
                    context.getString(R.string.mi_updates_changed),
                )
            preferences.lastAppCheck().set(Date().time)
            val result =
                release?.let { AppUpdateResult.NewUpdate(it) } ?: AppUpdateResult.NoNewUpdate
            if (doExtrasAfterNewUpdate && result is AppUpdateResult.NewUpdate) {
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        preferences.appShouldAutoUpdate().get() != AppDownloadInstallJob.NEVER
                ) {
                    AppDownloadInstallJob.start(
                        context,
                        null,
                        false,
                        waitUntilIdle = true,
                        version = result.release.version,
                    )
                }
                AppUpdateNotifier(context)
                    .promptUpdate(
                        result.release.info,
                        result.release.downloadLink,
                        result.release.releaseLink,
                        result.release.version,
                    )
            }

            result
        }
    }
}

const val GITHUB_REPO: String = "Pon4ick/Neko-mi"

const val REPO_URL = "https://github.com/$GITHUB_REPO"

val RELEASE_URL = PublicReleases.page(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)

const val LATEST_COMMIT_URL = "https://github.com/$GITHUB_REPO/commits/main"
