package org.nekomanga.data.extensions

import android.content.Context
import androidx.core.content.edit

internal fun ExtensionIdentity.acceptsGrant(grant: String?): Boolean {
    val parts = grant?.split(':', limit = 3) ?: return false
    val approvedCode = parts.getOrNull(1)?.toLongOrNull() ?: return false
    return parts.size == 3 && parts[0] == id && parts[2] == signer && approvedCode in 1..code
}

internal val ExtensionIdentity.trustKey
    get() = "$firstInstallTime:$installKey"

internal fun ExtensionIdentity.acceptsTrust(value: String?) =
    firstInstallTime > 0 &&
        value?.substringBefore(':') == firstInstallTime.toString() &&
        acceptsGrant(value.substringAfter(':'))

internal class ExtensionTrust(context: Context) {
    private val grants = context.getSharedPreferences("extension_trust", Context.MODE_PRIVATE)

    fun allows(entry: ExtensionIdentity) = entry.acceptsTrust(grants.getString(entry.id, null))

    fun remember(entry: ExtensionIdentity) = grants.edit { putString(entry.id, entry.trustKey) }

    fun revoke(entry: ExtensionIdentity) = grants.edit { remove(entry.id) }

    // Drop missing or changed packages and advance the minimum version after an update.
    fun reconcile(installed: List<ExtensionIdentity>) {
        val entries = installed.associateBy { it.id }
        grants.edit {
            for ((id, grant) in grants.all) {
                val entry = entries[id]
                if (entry == null || !entry.acceptsTrust(grant as? String)) remove(id)
                else if (grant != entry.trustKey) putString(id, entry.trustKey)
            }
        }
    }
}
