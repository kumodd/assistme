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

val usePlayDynamicAiRuntime = providers.gradleProperty("usePlayDynamicAiRuntime").orNull?.toBoolean() == true

rootProject.name = "PersonalAiMemory"
include(":shared-protocol")
include(":recorder-app")
include(":primary-app")
if (usePlayDynamicAiRuntime) {
    include(":ai_runtime")
}
include(":kiosk-dpc")
