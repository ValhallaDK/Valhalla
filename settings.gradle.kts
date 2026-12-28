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
        // Only this test-only artifact family uses the alternate Maven Central endpoint when requested.
        // All application dependencies remain on their normal repositories.
        if (providers.gradleProperty("robolectricSdkMirror").orNull == "true") {
            exclusiveContent {
                forRepository {
                    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
                }
                filter { includeModule("org.robolectric", "android-all-instrumented") }
            }
        }
        mavenCentral()
    }
}
rootProject.name = "ValhallaTV"
include(":app")
