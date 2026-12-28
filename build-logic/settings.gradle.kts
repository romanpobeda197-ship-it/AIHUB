pluginManagement {
    repositories {
        // Resolve Kotlin DSL markers and implementation directly from their
        // publisher. Maven Central rate limiting must not block portal lookup.
        exclusiveContent {
            forRepository { gradlePluginPortal() }
            filter {
                includeGroup("org.gradle.kotlin.kotlin-dsl")
                includeGroup("org.gradle.kotlin")
            }
        }
        google()
        mavenCentral {
            if (System.getenv("KAITHUB_CI_USE_CENTRAL_MIRROR") == "1") {
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral {
            if (System.getenv("KAITHUB_CI_USE_CENTRAL_MIRROR") == "1") {
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
