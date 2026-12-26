-dontobfuscate

-keep,allowoptimization class eu.kanade.tachiyomi.** { public protected *; }
-keep,allowoptimization class tachiyomi.** { public protected *; }
-keep,allowoptimization class org.nekomanga.** { public protected *; }
-keep,allowoptimization class androidx.preference.** { *; }
-keep,allowoptimization class kotlin.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }
-keep,allowoptimization class okhttp3.** { public protected *; }
-keep,allowoptimization class okio.** { public protected *; }
-keep,allowoptimization class logcat.** { public protected *; }
-keep,allowoptimization class org.jsoup.** { public protected *; }
-keep,allowoptimization class com.google.gson.** { public protected *; }
-keep,allowoptimization class uy.kohesive.injekt.** { public protected *; }
-keep class androidx.window.** { *; }
-dontwarn androidx.window.**
-keep class com.crashlytics.** { *; }
-dontwarn com.crashlytics.**
-keep class com.google.firebase.installations.** {*; }
-keep interface com.google.firebase.installations.** {*; }
# Design library
-dontwarn com.google.android.material.**
-keep class com.google.android.material.** { *; }
-keep interface com.google.android.material.** { *; }
-keep public class com.google.android.material.R$* { *; }

-keep class com.hippo.image.** { *; }
-keep interface com.hippo.image.** { *; }
-dontwarn nucleus.view.NucleusActionBarActivity

# Extensions may require methods unused in the core app
-keep class org.jsoup.** { *; }
-keep class kotlin.** { *; }
-keep class okhttp3.** { *; }
-keep class com.google.gson.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Coil3
-keep class * extends coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * extends coil3.util.FetcherServiceLoaderTarget { *; }


##---------------End: proguard configuration for RxJava 1.x  ----------

##---------------Begin: proguard configuration for Gson  ----------
# Gson uses generic type information stored in a class file when working with fields. Proguard
# removes such information by default, so configure it to keep all of it.
-keepattributes Signature

# For using GSON @Expose annotation
-keepattributes *Annotation*

# Gson specific classes
-dontwarn sun.misc.**

# Prevent proguard from stripping interface information from TypeAdapter, TypeAdapterFactory,
# JsonSerializer, JsonDeserializer instances (so they can be used in @JsonAdapter)
-keep class * extends com.google.gson.TypeAdapter
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# Prevent R8 from leaving Data object members always null
-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}
##---------------End: proguard configuration for Gson  ----------

##---------------Begin: proguard configuration for kotlinx.serialization  ----------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt # core serialization annotations

# kotlinx-serialization-json specific. Add this if you have java.lang.NoClassDefFoundError kotlinx.serialization.json.JsonObjectSerializer
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class org.nekomanga.**$$serializer { *; }
-keepclassmembers class org.nekomanga.** {
    *** Companion;
}
-keepclasseswithmembers class org.nekomanga.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class eu.kanade.**$$serializer { *; }
-keepclassmembers class eu.kanade.** {
    *** Companion;
}
-keepclasseswithmembers class eu.kanade.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep class kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.** {
    <methods>;
}


#Remove after lifecyle 2.8.3
-if public class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static *** getLocalLifecycleOwner();
}
-keep public class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static *** getLocalLifecycleOwner();
}

##---------------End: proguard configuration for kotlinx.serialization  ----------
-keep class eu.kanade.tachiyomi.source.online.HttpSource { *; }
-keep interface eu.kanade.tachiyomi.source.Source { *; }
-keep class eu.kanade.tachiyomi.source.Source$DefaultImpls { *; }
-keep class eu.kanade.tachiyomi.AppInfo { public *; }
-keep class eu.kanade.tachiyomi.network.JavaScriptEngine { public *; }
-keep class eu.kanade.tachiyomi.util.ImageDecoder { public *; }
-keep class eu.kanade.tachiyomi.util.JsoupExtensionsKt { public *; }
-keep interface eu.kanade.tachiyomi.source.SourceFactory { *; }
-keep interface eu.kanade.tachiyomi.source.ConfigurableSource { *; }
-keep class eu.kanade.tachiyomi.source.ConfigurableSource* { *; }
-keep class androidx.preference.** { public *; protected *; }
-keep class eu.kanade.tachiyomi.source.model.* { *; }
-keep class eu.kanade.tachiyomi.network.HttpException { *; }
-keep class eu.kanade.tachiyomi.network.RequestsKt { *; }
-keep class eu.kanade.tachiyomi.network.OkHttpExtensionsKt { *; }
-keep class eu.kanade.tachiyomi.source.online.ParsedHttpSource { *; }
-keep class eu.kanade.tachiyomi.source.CatalogueSource** { *; }
-keep class eu.kanade.tachiyomi.source.ResolvableSource** { *; }
-keep class eu.kanade.tachiyomi.source.UnmeteredSource { *; }
-keep class rx.** { *; }
-keep class eu.kanade.tachiyomi.network.NetworkHelper { public *; }
-keep class eu.kanade.tachiyomi.network.AndroidCookieJar { *; }
-keep interface eu.kanade.tachiyomi.network.ProgressListener { *; }
-keep class eu.kanade.tachiyomi.network.interceptor.** { *; }
-keep class eu.kanade.tachiyomi.network.NetworkHelper$UncaughtExceptionInterceptor { *; }
-keep class org.nekomanga.core.network.interceptor.UserAgentInterceptor { *; }
-keep class tachiyomi.core.network.interceptors.CloudflareInterceptor { *; }
-keep class okhttp3.brotli.** { *; }
-keep class okhttp3.zstd.** { *; }
# InkStory calls the Okio facade directly from its own DEX.
-keep class com.squareup.zstd.okio.OkioZstd { public static *; }
# libzstd-kmp looks up both classes and their byte counters by name during JNI startup.
-keep class com.squareup.zstd.ZstdCompressor { *; }
-keep class com.squareup.zstd.ZstdDecompressor { *; }
