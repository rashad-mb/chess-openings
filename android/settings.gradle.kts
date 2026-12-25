pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven-central.storage-download.googleapis.com/maven2") // Google's copy, for when Central is down
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://maven-central.storage-download.googleapis.com/maven2")
    }
}
rootProject.name = "Openings"
include(":app")
