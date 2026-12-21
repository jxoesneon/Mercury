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

rootProject.name = "Mercury"

include(
    ":domain",
    ":core:index",
    ":core:physics",
    ":core:search",
    ":core:notifications",
    ":core:wellbeing",
    ":core:iconpack",
    ":core:profiles",
    ":core:backup",
    ":plugin-sdk",
    ":platform:android",
    ":ui",
    ":app",
)
