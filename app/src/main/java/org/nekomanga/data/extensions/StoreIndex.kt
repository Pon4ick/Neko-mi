package org.nekomanga.data.extensions

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Read only the fields needed to browse an inline Mihon store. Metadata does not grant trust.
@Serializable
internal data class StoreIndex(
    @ProtoNumber(101) @SerialName("extensionList") val extensionList: Catalog,
    @ProtoNumber(3) @SerialName("signingKey") val signingKey: String? = null,
    @ProtoNumber(1) @SerialName("name") val name: String? = null,
    @ProtoNumber(5) @SerialName("iconUrl") val icon: String? = null,
) {
    @Serializable
    data class Catalog(@ProtoNumber(1) @SerialName("extensions") val extensions: List<Item>)

    @Serializable
    data class Item(
        @ProtoNumber(1) @SerialName("name") val name: String,
        @ProtoNumber(2) @SerialName("packageName") val id: String,
        @ProtoNumber(3) @SerialName("resources") val resources: Resources,
        @ProtoNumber(5) @SerialName("versionCode") val code: Long,
        @ProtoNumber(6) @SerialName("versionName") val version: String,
        @ProtoNumber(8) @SerialName("sources") val sources: List<Source>,
    ) {
        fun toPackage(): ExtensionPackage {
            val url = requireNotNull(resources.apk.toHttpUrlOrNull())
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
            val languages = sources.map { it.language }.distinct().joinToString()
            return ExtensionPackage(
                name,
                id,
                languages,
                version,
                code,
                url.toString(),
                icon = safeIcon(resources.icon),
            )
        }
    }

    @Serializable
    data class Resources(
        @ProtoNumber(1) @SerialName("apkUrl") val apk: String,
        @ProtoNumber(2) @SerialName("iconUrl") val icon: String? = null,
    )

    @Serializable data class Source(@ProtoNumber(3) @SerialName("language") val language: String)
}
