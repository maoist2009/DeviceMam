import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.protobuf)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.aboutlibraries)
}

android {
    namespace = "io.nekohasekai.sagernet"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        buildConfigField("String", "VERSION_NAME", "\"1.0.0\"")
        buildConfigField("int", "VERSION_CODE", "100")
        buildConfigField("String", "FLAVOR", "\"oss\"")
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        aidl = true
        buildConfig = true
        viewBinding = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols.add("**/*.so")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("src/main/aboutlibraries/config")
        includePlatform = true
    }
    export {
        excludeFields.addAll("name", "description", "developers", "funding", "licenses", "organization", "scm", "website", "License")
        prettyPrint = true
    }
}

dependencies {
    implementation(project(":orgpolicy"))
    api(fileTree("libs") { include("*.jar") })
    implementation(project(":exclave-plugin-api"))
    implementation(project(":exclave-proto-stub"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.preference)
    implementation(libs.google.flexbox)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.work.multiprocess)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.ktx)
    implementation(libs.google.material)
    implementation(libs.gson)
    implementation(libs.bouncycastle)
    implementation(libs.zxing.core)
    implementation(libs.snakeyaml)
    implementation(libs.material.about.library)
    implementation(libs.process.phoenix)
    implementation(libs.kryo)
    implementation(libs.jini.lib)
    implementation(libs.markwon.core)
    implementation(libs.recyclerview.fastscroll) {
        exclude(group = "androidx.recyclerview")
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.editorkit)
    implementation(libs.editorkit.language.json)
    implementation(libs.aboutlibraries.core)
    coreLibraryDesugaring(libs.android.desugar)
}

abstract class EnsureExclaveNativeLibsTask : DefaultTask() {
    @get:InputFile
    abstract val versionFile: RegularFileProperty

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Internal
    abstract val jniLibsDir: DirectoryProperty

    @get:Internal
    abstract val stampFile: RegularFileProperty

    private fun readVersionName(): String {
        val props = Properties()
        versionFile.get().asFile.inputStream().use { props.load(it) }
        return props.getProperty("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("VERSION_NAME not found in ${versionFile.get().asFile}")
    }

    private fun containsAsciiBytes(file: File, needle: String): Boolean {
        if (!file.isFile || file.length() < 10_000_000L) return false
        val target = needle.toByteArray(Charsets.US_ASCII)
        val buf = ByteArray(1024 * 1024)
        var matchLen = 0
        file.inputStream().buffered().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                for (i in 0 until read) {
                    val b = buf[i]
                    if (b == target[matchLen]) {
                        matchLen++
                        if (matchLen == target.size) return true
                    } else {
                        matchLen = if (b == target[0]) 1 else 0
                    }
                }
            }
        }
        return false
    }

    private fun downloadAndExtractSo(version: String, abi: String, targetFile: File) {
        val url = "https://github.com/ExclaveNetwork/Exclave/releases/download/$version/Exclave-$version-$abi.apk"
        val entryPath = "lib/$abi/libgojni.so"
        logger.lifecycle("Fetching Exclave $version native lib ($abi) from $url")
        targetFile.parentFile.mkdirs()
        val tmpApk = File.createTempFile("exclave-$version-$abi-", ".apk")
        val tmpSo = File.createTempFile("libgojni-$abi-", ".so.tmp", targetFile.parentFile)
        try {
            val conn = URI.create(url).toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.setRequestProperty("User-Agent", "Gradle-ExclaveNativeSync")
            if (conn.responseCode !in 200..299) {
                error("Failed to download $url: HTTP ${conn.responseCode} ${conn.responseMessage}")
            }
            conn.inputStream.buffered().use { input ->
                tmpApk.outputStream().buffered().use { out -> input.copyTo(out) }
            }
            var expectedSize = -1L
            ZipFile(tmpApk).use { zip ->
                val entry = zip.getEntry(entryPath)
                    ?: error("$entryPath missing inside $url")
                expectedSize = entry.size
                zip.getInputStream(entry).buffered().use { input ->
                    tmpSo.outputStream().buffered().use { out -> input.copyTo(out) }
                }
            }
            if ((expectedSize > 0 && tmpSo.length() != expectedSize) || !containsAsciiBytes(tmpSo, "Java_libexclavecore_")) {
                error("Downloaded $entryPath from $url failed size/JNI symbol verification")
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpSo.renameTo(targetFile)) {
                tmpSo.copyTo(targetFile, overwrite = true)
                tmpSo.delete()
            }
        } finally {
            tmpApk.delete()
            if (tmpSo.exists()) tmpSo.delete()
        }
    }

    @TaskAction
    fun ensure() {
        val version = readVersionName()
        val stamp = stampFile.get().asFile
        val jniRoot = jniLibsDir.get().asFile
        val targetAbis = abis.get()
        stamp.parentFile.mkdirs()
        val lockFile = File(stamp.parentFile, ".exclave-native.lock")

        RandomAccessFile(lockFile, "rw").channel.use { channel ->
            channel.lock().use {
                val currentStamp = if (stamp.isFile) stamp.readText().trim() else ""
                var allValid = currentStamp == version
                if (allValid) {
                    for (abi in targetAbis) {
                        val so = File(jniRoot, "$abi/libgojni.so")
                        if (!containsAsciiBytes(so, "Java_libexclavecore_")) {
                            allValid = false
                            break
                        }
                    }
                }
                if (allValid) return

                for (abi in targetAbis) {
                    val so = File(jniRoot, "$abi/libgojni.so")
                    if (currentStamp != version || !containsAsciiBytes(so, "Java_libexclavecore_")) {
                        downloadAndExtractSo(version, abi, so)
                    }
                }
                stamp.writeText("$version\n")
            }
        }
    }
}

val requestedExclaveAbis = (findProperty("targetAbis") as? String)
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.distinct()
    ?.takeIf { it.isNotEmpty() }
    ?: if ((findProperty("includeX86_64") as? String)?.toBoolean() == true) {
        listOf("arm64-v8a", "x86_64")
    } else {
        listOf("arm64-v8a")
    }

val ensureExclaveNativeLibs = tasks.register<EnsureExclaveNativeLibsTask>("ensureExclaveNativeLibs") {
    versionFile.set(project.file("../version.properties"))
    jniLibsDir.set(project.file("src/main/jniLibs"))
    stampFile.set(project.file("libs/.exclave-native-version"))
    abis.set(requestedExclaveAbis)
}

tasks.matching {
    it.name == "preBuild" || it.name.contains("JniLibFolders", ignoreCase = true)
}.configureEach {
    dependsOn(ensureExclaveNativeLibs)
}

