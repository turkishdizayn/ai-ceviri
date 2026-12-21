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

rootProject.name = "ai-ceviri"
include(":core", ":server")
// Sunucu imajı derlenirken (Docker) Android SDK yoktur; uygulama modülü atlanır.
if (System.getenv("SERVER_ONLY") != "1") {
    include(":app")
}
