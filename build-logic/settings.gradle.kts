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
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
