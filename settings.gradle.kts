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
    maven("https://jitpack.io")
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
  }
}

rootProject.name = "GuardianOps"

include(":app")
include(":orgpolicy")

include(":exclave-proto")
project(":exclave-proto").projectDir = file("external/Exclave/library/proto")
include(":exclave-proto-stub")
project(":exclave-proto-stub").projectDir = file("external/Exclave/library/proto-stub")
include(":exclave-plugin-api")
project(":exclave-plugin-api").projectDir = file("external/Exclave/plugin/api")
include(":exclave-app")
project(":exclave-app").projectDir = file("external/Exclave/app")

include(":owndroid-app")
project(":owndroid-app").projectDir = file("external/OwnDroid/app")

include(":installerx-hidden-api")
project(":installerx-hidden-api").projectDir = file("external/InstallerX/hidden-api")
include(":installerx-app-process")
project(":installerx-app-process").projectDir = file("external/InstallerX/app-process")
include(":installerx-app")
project(":installerx-app").projectDir = file("external/InstallerX/app")
