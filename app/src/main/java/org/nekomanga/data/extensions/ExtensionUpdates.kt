package org.nekomanga.data.extensions

import java.io.IOException

internal data class UpdateReport(val updates: List<ExtensionUpdate>, val failed: List<String>)

internal suspend fun checkExtensionUpdates(
    urls: Set<String>,
    installed: Map<String, ExtensionIdentity>,
): UpdateReport {
    val found = mutableListOf<ExtensionUpdate>()
    val failed = mutableListOf<String>()
    for (url in urls) {
        try {
            ExtensionIndex.fetch(url)
                .filter { it.id in installed }
                .mapTo(found) { ExtensionUpdate(url, it) }
        } catch (_: IOException) {
            failed.add(url)
        } catch (_: IllegalArgumentException) {
            failed.add(url)
        }
    }
    return UpdateReport(availableUpdates(installed, found), failed)
}

internal data class ExtensionUpdate(val url: String, val pkg: ExtensionPackage)

internal fun availableUpdates(
    installed: Map<String, ExtensionIdentity>,
    candidates: List<ExtensionUpdate>,
) =
    matchingPackages(installed, candidates).filter {
        installed.getValue(it.pkg.id).code < it.pkg.code
    }

internal fun matchingPackages(
    installed: Map<String, ExtensionIdentity>,
    candidates: List<ExtensionUpdate>,
) =
    candidates
        .filter { (_, pkg) ->
            val current = installed[pkg.id] ?: return@filter false
            pkg.signer == null || current.signer.equals(pkg.signer, true)
        }
        .sortedByDescending { it.pkg.code }
        .distinctBy { it.pkg.id }
        .sortedBy { it.pkg.name }
