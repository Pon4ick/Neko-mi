pluginManagement {
  repositories {
    gradlePluginPortal()
    google()
    mavenCentral()
  }
}

dependencyResolutionManagement {
  versionCatalogs {
    create("kotlinx") { from(files("gradle/kotlinx.versions.toml")) }
    create("androidx") { from(files("gradle/androidx.versions.toml")) }
    create("compose") { from(files("gradle/compose.versions.toml")) }
  }
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    maven("https://maven-central.storage-download.googleapis.com/maven2/") {
      content { includeModule("io.reactivex", "rxjava") }
    }
    mavenCentral()
    google()
    maven { setUrl("https://jitpack.io") }
  }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "Neko"

include(":app")

include(":core")

include(":constants")

include(":baselineprofile")
