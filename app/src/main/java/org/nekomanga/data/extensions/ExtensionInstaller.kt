package org.nekomanga.data.extensions

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.nekomanga.mi.sources.SourceLoader

internal data class ExtensionIdentity(
    val id: String,
    val code: Long,
    val version: String,
    val signer: String,
    val firstInstallTime: Long = 0,
    val name: String = id.substringAfterLast('.'),
) {
    val installKey
        get() = "$id:$code:$signer"

    fun matches(pkg: ExtensionPackage) =
        id == pkg.id &&
            version == pkg.version &&
            code == pkg.code &&
            (pkg.signer == null || signer.equals(pkg.signer, ignoreCase = true))
}

internal enum class InstallOutcome {
    Installed,
    Enable,
    NeedsTrust,
    Cancelled,
    Failed,
}

internal fun installOutcome(
    expected: String,
    previous: String?,
    result: Int,
    installed: ExtensionIdentity?,
    trusted: Boolean,
    allowRun: Boolean = false,
): InstallOutcome {
    // Some installers return RESULT_CANCELED even after Android replaces the package.
    if (
        installed?.installKey == expected && (result == Activity.RESULT_OK || previous != expected)
    ) {
        return when {
            trusted -> InstallOutcome.Installed
            allowRun && result == Activity.RESULT_OK && installed.firstInstallTime > 0 ->
                InstallOutcome.Enable
            else -> InstallOutcome.NeedsTrust
        }
    }
    return if (result == Activity.RESULT_CANCELED) InstallOutcome.Cancelled
    else InstallOutcome.Failed
}

internal data class ExtensionArchive(val identity: ExtensionIdentity, val file: File)

@Suppress("DEPRECATION")
internal class ExtensionInstaller(private val context: Context) {
    private val manager = context.packageManager
    private val flags =
        PackageManager.GET_META_DATA or
            PackageManager.GET_CONFIGURATIONS or
            (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES)

    private fun inspect(info: PackageInfo): ExtensionIdentity {
        require(info.reqFeatures.orEmpty().any { it.name == "tachiyomi.extension" })
        val metadata = requireNotNull(info.applicationInfo?.metaData)
        require(metadata.getFloat("tachiyomix.extensionLib") == 1.6f)
        require(!metadata.getString("tachiyomi.extension.class").isNullOrBlank())
        val certificates =
            if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else info.signatures
        val certificate = requireNotNull(certificates?.singleOrNull())
        val digest =
            MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).toHexString()
        return ExtensionIdentity(
            info.packageName,
            PackageInfoCompat.getLongVersionCode(info),
            requireNotNull(info.versionName),
            digest,
            info.firstInstallTime,
            if (info.firstInstallTime > 0)
                manager
                    .getApplicationLabel(requireNotNull(info.applicationInfo))
                    .toString()
                    .removePrefix("Tachiyomi: ")
            else info.packageName.substringAfterLast('.'),
        )
    }

    fun installed(packageName: String): ExtensionIdentity =
        inspect(manager.getPackageInfo(packageName, flags))

    fun installed(): List<ExtensionIdentity> =
        manager
            .getInstalledPackages(flags)
            .mapNotNull { info ->
                try {
                    inspect(info)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            .sortedBy { it.id }

    suspend fun download(
        index: String,
        pkg: ExtensionPackage,
        progress: (Int?) -> Unit,
    ): ExtensionArchive {
        val url =
            if (index.endsWith("/index.min.json"))
                requireNotNull(index.toHttpUrl().resolve("apk/${pkg.apk}"))
            else pkg.apk.toHttpUrl()
        require(url.isHttps)
        val call = ExtensionIndex.client.newCall(Request.Builder().url(url).build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            try {
                val archive =
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val size = response.body.contentLength()
                        progress(if (size > 0) 0 else null)
                        prepare(response.body.byteStream(), pkg) { bytes ->
                            if (size > 0) progress((bytes * 100 / size).coerceAtMost(100).toInt())
                        }
                    }
                continuation.resume(archive)
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    }

    fun local(uri: Uri): ExtensionArchive =
        requireNotNull(context.contentResolver.openInputStream(uri)).use { prepare(it, null) }

    private fun prepare(
        input: InputStream,
        expected: ExtensionPackage?,
        copied: (Long) -> Unit = {},
    ): ExtensionArchive {
        val dir = File(context.cacheDir, "extension-apks").apply { mkdirs() }
        dir.listFiles()
            ?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }
            ?.forEach { it.delete() }
        val file = File.createTempFile("extension-", ".apk", dir)
        var ready = false
        try {
            file.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 64L * 1024 * 1024)
                    output.write(buffer, 0, count)
                    copied(total)
                }
            }
            val identity = inspect(requireNotNull(manager.getPackageArchiveInfo(file.path, flags)))
            require(expected == null || identity.matches(expected))
            val current =
                try {
                    inspect(manager.getPackageInfo(identity.id, flags))
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            require(current == null || identity.acceptsGrant(current.installKey))
            ready = true
            return ExtensionArchive(identity, file)
        } finally {
            if (!ready) file.delete()
        }
    }

    fun installIntent(archive: ExtensionArchive): Intent {
        val uri =
            FileProvider.getUriForFile(context, "${context.packageName}.provider", archive.file)
        return Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    // Only the system-installed APK can supply executable code. Bind consent to this exact
    // selection.
    fun discover(approved: ExtensionIdentity): List<Source> {
        val info = manager.getPackageInfo(approved.id, flags)
        require(inspect(info) == approved)
        val app = requireNotNull(info.applicationInfo)
        val loader = SourceLoader(app.sourceDir, context.classLoader, approved)
        val classes = requireNotNull(app.metaData.getString("tachiyomi.extension.class"))
        val sources =
            classes.split(';').flatMap { raw ->
                val name = raw.trim().let { if (it.startsWith('.')) approved.id + it else it }
                val type = loader.loadClass(name)
                require(type.classLoader === loader)
                when (val instance = type.getDeclaredConstructor().newInstance()) {
                    is SourceFactory -> instance.createSources()
                    is Source -> listOf(instance)
                    else -> throw IllegalArgumentException()
                }
            }
        require(sources.isNotEmpty() && sources.distinctBy { it.id }.size == sources.size)
        return sources
    }
}
