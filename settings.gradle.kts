pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ReOrgz"
include(":liborgzly", ":core", ":app")

// GitHub passes compiled work from the branch to the release in this folder.
System.getenv("BUILD_CACHE")?.let { folder -> buildCache { local { directory = File(folder) } } }
