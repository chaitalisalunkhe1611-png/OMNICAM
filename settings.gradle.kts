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

rootProject.name = "OmniCam"

include(
    ":app",
    ":ui",
    ":camera-core",
    ":settings-engine",
    ":storage",
    ":device-profiler",
    ":processing-pipeline",
    ":ml",
)
