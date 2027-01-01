pluginManagement {
    repositories {
        google()
        // Google's copy of Maven Central. Maven Central itself often refuses requests.
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
    }
}

rootProject.name = "ReOrgz"
include(":desktop")
// The desktop app's Nix package has no Android SDK, so it leaves out the phone.
if (System.getenv("DESKTOP_ONLY") == null) include(":app")

// GitHub passes compiled work from the branch to the release in this folder.
System.getenv("BUILD_CACHE")?.let { folder -> buildCache { local { directory = File(folder) } } }
