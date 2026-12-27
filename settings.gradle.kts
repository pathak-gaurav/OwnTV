pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            // GitHub-hosted runners are frequently rate-limited by Maven Central. Use Google's
            // documented Cloud Storage mirror first on Actions only; official Maven Central remains
            // the fallback for artifacts newer than the mirror or missing from it.
            maven {
                name = "GoogleMavenCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // A libmpv built on this PC (OwnTV_libmpv's buildscripts/wsl_build.sh), only while
        // the build command carries -Powntv.libmpvLocalRepo=<folder> (never a file) — core's :player-core then asks
        // for version "local". Core's settings carry the same lines.
        providers.gradleProperty("owntv.libmpvLocalRepo").orNull?.let { dir ->
            maven {
                name = "LocalLibmpv"
                url = uri(file(dir))
                content { includeVersion("tv.own.owntv", "libmpv", "local") }
            }
        }
        google()
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            // GitHub-hosted runners are frequently rate-limited by Maven Central. Use Google's
            // documented Cloud Storage mirror first on Actions only; official Maven Central remains
            // the fallback for artifacts newer than the mirror or missing from it.
            maven {
                name = "GoogleMavenCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        mavenCentral()
        // OwnTV's own Maven repository — public, no login: tv.own.owntv:core and :player-core
        // (built from https://github.com/ahXN00/OwnTV_Core) and tv.own.owntv:libmpv, the mpv engine
        // (https://github.com/ahXN00/OwnTV_libmpv). Served from OwnTV_Core's gh-pages branch.
        maven {
            name = "OwnTV"
            url = uri("https://ahxn00.github.io/OwnTV_Core/maven")
            content { includeGroup("tv.own.owntv") }
        }
    }
}

// Use the shared libraries checked into this repository by default.
val playerSource = providers.gradleProperty("owntv.corePath").orNull?.takeIf { it.isNotBlank() } ?: "OwnTV_Core"
check(file("$playerSource/settings.gradle.kts").isFile) {
    "Missing player source at $playerSource. Check the checkout or the owntv.corePath override."
}
includeBuild(playerSource)

rootProject.name = "OwnTV"
include(":app")
// Baseline-profile generator. Test-only module: it ships nothing to users, it records
// the cold-start journey on a device and writes the profile :app packages.
include(":baselineprofile")
 