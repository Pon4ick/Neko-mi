package org.nekomanga.mi.backup

import kotlinx.coroutines.CancellationException

private const val MAX_AUTO_BACKUPS = 6

/** Keep the validated file even if the storage provider fails during cleanup. */
internal inline fun <T> rotateBackups(
    previous: List<T>,
    filename: String,
    crossinline name: (T) -> String?,
    delete: (T) -> Boolean,
    onCleanupFailure: () -> Unit,
    writeAndValidate: () -> String,
): String {
    // Some providers reuse an existing file for two runs in the same minute.
    check(previous.none { name(it) == filename }) { "Automatic backup already exists" }
    val expired = previous.sortedByDescending { name(it) }.drop(MAX_AUTO_BACKUPS - 1)
    val result = writeAndValidate()
    for (old in expired) {
        val removed =
            try {
                delete(old)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                false
            }
        if (!removed) onCleanupFailure()
    }
    return result
}
