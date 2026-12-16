pluginManagement {
    repositories {
        google()
        if (System.getenv("FILORAX_USE_CENTRAL_MIRROR") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("FILORAX_USE_CENTRAL_MIRROR") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter { includeModule("com.github.thegrizzlylabs", "sardine-android") }
        }
    }
    versionCatalogs {
        create("libs") { from(files(".nextplayer/gradle/libs.versions.toml")) }
    }
}
rootProject.name = "StreamPlayer"
include(":app")

check(file(".nextplayer/feature/player/build.gradle.kts").isFile) {
    "Run python3 tools/bootstrap-nextplayer.py before invoking Gradle."
}
val nextModules = listOf("common", "data", "database", "datastore", "domain", "media", "model", "ui")
for (module in nextModules) {
    include(":core:$module")
    project(":core:$module").projectDir = file(".nextplayer/core/$module")
}
include(":feature:player")
project(":feature:player").projectDir = file(".nextplayer/feature/player")
include(":feature:videopicker")
project(":feature:videopicker").projectDir = file(".nextplayer/feature/videopicker")
// Gradle 9 requires a real directory for intermediate project descriptors too.
project(":core").projectDir = file(".nextplayer/core")
project(":feature").projectDir = file(".nextplayer/feature")
