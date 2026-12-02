pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "NoteLS-Desktop"
include(":calendar-core")
project(":calendar-core").projectDir = file("../shared/calendar-core")
