pluginManagement {
    repositories {
        google()
        mavenCentral() // Chaquopy 的 Gradle 插件在 Maven Central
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

rootProject.name = "xiwei-android"
include(":core", ":app")
