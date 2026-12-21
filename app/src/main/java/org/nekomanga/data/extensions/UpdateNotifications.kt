package org.nekomanga.data.extensions

internal fun UpdateReport.notificationKeys(
    installed: Map<String, ExtensionIdentity>,
    previous: Set<String>,
): Set<String> {
    val versions = updates.associate { it.pkg.id to it.pkg.code }.toMutableMap()
    // A failed repository may still have the highest version for this package.
    if (failed.isNotEmpty()) {
        for (key in previous) {
            val parts = key.split(':', limit = 3)
            if (parts.size != 3) continue
            val (id, version, signer) = parts
            val current = installed[id] ?: continue
            val code = version.toLongOrNull() ?: continue
            if (current.signer == signer && code > current.code) {
                versions[id] = maxOf(code, versions[id] ?: 0L)
            }
        }
    }
    return versions.mapTo(mutableSetOf()) { (id, code) ->
        "$id:$code:${installed.getValue(id).signer}"
    }
}
