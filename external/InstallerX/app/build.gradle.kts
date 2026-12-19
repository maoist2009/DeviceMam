import com.mikepenz.aboutlibraries.plugin.DuplicateMode
import com.mikepenz.aboutlibraries.plugin.DuplicateRule
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.androidx.room3)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.aboutlibraries)
}

android {
    namespace = "com.rosan.installer"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
        buildConfigField("int", "BUILD_LEVEL", "2")
        buildConfigField("String", "VERSION_NAME", "\"1.0.0\"")
        buildConfigField("int", "VERSION_CODE", "520")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
        aidl = true
    }

    packaging {
        jniLibs {
            excludes += setOf(
                "lib/*/libandroidx.graphics.path.so",
                "lib/*/libdatastore_shared_counter.so",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

aboutLibraries {
    library {
        duplicationMode = DuplicateMode.MERGE
        duplicationRule = DuplicateRule.SIMPLE
    }
}

private val minApksignerBuildTools = "36.0.0"

private fun buildToolsVersionParts(version: String): List<Int> = version
    .substringBefore('-')
    .split('.')
    .map { it.toIntOrNull() ?: 0 }
    .let { parts -> parts + List((3 - parts.size).coerceAtLeast(0)) { 0 } }

private fun compareBuildToolsVersions(left: String, right: String): Int = buildToolsVersionParts(left).zip(buildToolsVersionParts(right))
    .firstOrNull { (leftPart, rightPart) -> leftPart != rightPart }
    ?.let { (leftPart, rightPart) -> leftPart.compareTo(rightPart) }
    ?: 0

private fun selectApksignerJar(sdkDirectory: File): File {
    val buildToolsDirectory = sdkDirectory.resolve("build-tools")
    val selectedDirectory = buildToolsDirectory
        .listFiles()
        .orEmpty()
        .asSequence()
        .filter { it.isDirectory }
        .filter { it.resolve("lib/apksigner.jar").isFile }
        .filter { compareBuildToolsVersions(it.name, minApksignerBuildTools) >= 0 }
        .minWithOrNull { left, right -> compareBuildToolsVersions(left.name, right.name) }
        ?: error(
            "Build Tools >= $minApksignerBuildTools with lib/apksigner.jar are required",
        )
    return selectedDirectory.resolve("lib/apksigner.jar")
}

val fixedApksignerFile = layout.buildDirectory.file("repacked-libs/apksigner-fixed.jar")
val apksignerJar = androidComponents.sdkComponents.sdkDirectory.zip(fixedApksignerFile) { sdkDirectory, outRegularFile ->
    val srcJar = selectApksignerJar(sdkDirectory.asFile)
    val outFile = outRegularFile.asFile
    if (!outFile.isFile || outFile.lastModified() < srcJar.lastModified()) {
        outFile.parentFile.mkdirs()
        val seen = HashSet<String>()
        ZipFile(srcJar).use { zf ->
            ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!seen.add(e.name)) continue
                    val newEntry = ZipEntry(e.name)
                    zos.putNextEntry(newEntry)
                    if (!e.isDirectory) {
                        zf.getInputStream(e).use { it.copyTo(zos) }
                    }
                    zos.closeEntry()
                }
            }
        }
    }
    outFile
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    coreLibraryDesugaring(libs.android.desugar)
    implementation(project(":orgpolicy"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.androidx.profileinstaller)
    implementation(files(apksignerJar))
    compileOnly(project(":installerx-hidden-api"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.splashscreen)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)

    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hiddenapibypass)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.viewmodel)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.appiconloader)
    implementation(libs.dhizuku.api)
    implementation(project(":installerx-app-process"))

    implementation(libs.aboutlibraries.core)
    implementation(libs.aboutlibraries.compose.m3)
    implementation(libs.timber)

    implementation(libs.miuix.core)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.material)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.glass.icons)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.navigation)

    implementation(libs.okhttp)
    implementation(libs.monetcompat)
    implementation(libs.androidx.palette)
    implementation(libs.focus.api)
    implementation(libs.materialKolor)
}
