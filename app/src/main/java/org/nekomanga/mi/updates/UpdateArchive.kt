package org.nekomanga.mi.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

internal data class UpdateIdentity(
    val id: String,
    val code: Long,
    val name: String?,
    val signers: Set<String>,
)

internal fun MiRelease.accepts(current: UpdateIdentity, apk: UpdateIdentity): Boolean =
    current.id == PACKAGE &&
        packageId == PACKAGE &&
        apk.id == PACKAGE &&
        apk.code == code.toLong() &&
        apk.code > current.code &&
        apk.name == version &&
        current.signers.isNotEmpty() &&
        current.signers == apk.signers

internal object UpdateArchive {
    private fun PackageInfo.identity(): UpdateIdentity {
        val certificates =
            if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        return UpdateIdentity(
            packageName,
            PackageInfoCompat.getLongVersionCode(this),
            versionName,
            certificates.orEmpty().map { it.toCharsString() }.toSet(),
        )
    }

    fun valid(context: Context, file: File, release: MiRelease): Boolean {
        val manager = context.packageManager
        val flags =
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val apk = manager.getPackageArchiveInfo(file.path, flags) ?: return false
        return release.accepts(
            manager.getPackageInfo(context.packageName, flags).identity(),
            apk.identity(),
        )
    }
}
