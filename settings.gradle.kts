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
rootProject.name = "DownloadMaster"
include(
    ":app",
    ":core:common", ":core:database", ":core:network", ":core:storage",
    ":core:security", ":core:designsystem", ":core:engine", ":core:background", ":core:files", ":core:cloud",
    ":feature:downloads", ":feature:browser", ":feature:videograbber",
    ":feature:filemanager", ":feature:mediaplayer", ":feature:scheduler",
    ":feature:settings", ":feature:cloud",
)
