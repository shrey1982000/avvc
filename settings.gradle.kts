pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        flatDir {
            dirs("lib")
        }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        google()
        mavenCentral()

    }
}

// settings.gradle.kts

// ... (pluginManagement and other settings remain the same)
include (":app")
include (":mediasoup-client")
rootProject.name = "Aavrtivideovcall"