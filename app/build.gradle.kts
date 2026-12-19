import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.secrets)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.guardianops.nkgpxv"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    val requestedAbis = (findProperty("targetAbis") as? String)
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

    ndk {
      abiFilters += requestedAbis
    }
  }

  androidResources {
    localeFilters += listOf("zh-rCN", "zh", "en")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  packaging {
    jniLibs {
      useLegacyPackaging = true
      excludes += setOf(
        "lib/*/libandroidx.graphics.path.so",
        "lib/*/libdatastore_shared_counter.so",
      )
    }
    resources {
      pickFirsts += listOf(
        "**/aboutlibraries.json",
        "META-INF/INDEX.LIST",
        "META-INF/io.netty.versions.properties",
      )
      excludes += setOf(
        "META-INF/LICENSE*",
        "META-INF/NOTICE*",
      )
    }
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.systemProperty("robolectric.conscryptMode", "OFF")
        it.jvmArgs("-Dfile.encoding=UTF-8")
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

abstract class CommonsCompressZipEntryCompatFactory :
  AsmClassVisitorFactory<InstrumentationParameters.None> {
  override fun isInstrumentable(classData: ClassData): Boolean =
    classData.className == "org.apache.commons.compress.archivers.zip.ZipArchiveEntry"

  override fun createClassVisitor(
    classContext: ClassContext,
    nextClassVisitor: ClassVisitor,
  ): ClassVisitor {
    val api = instrumentationContext.apiVersion.get()
    return object : ClassVisitor(api, nextClassVisitor) {
      override fun visitMethod(
        access: Int,
        name: String?,
        descriptor: String?,
        signature: String?,
        exceptions: Array<out String>?,
      ): MethodVisitor? {
        val mv = super.visitMethod(access, name, descriptor, signature, exceptions) ?: return null
        return object : MethodVisitor(api, mv) {
          override fun visitMethodInsn(
            opcode: Int,
            owner: String?,
            methodName: String?,
            methodDescriptor: String?,
            isInterface: Boolean,
          ) {
            val compatOwner = "com/rosan/installer/util/io/ZipEntryTimeCompat"
            val isGetter =
              (opcode == Opcodes.INVOKEVIRTUAL || opcode == Opcodes.INVOKESPECIAL) &&
                (owner == "java/util/zip/ZipEntry" ||
                  owner == "org/apache/commons/compress/archivers/zip/ZipArchiveEntry") &&
                (methodName == "getLastModifiedTime" ||
                  methodName == "getLastAccessTime" ||
                  methodName == "getCreationTime") &&
                methodDescriptor == "()Ljava/nio/file/attribute/FileTime;"

            if (isGetter) {
              super.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                compatOwner,
                methodName,
                "(Ljava/util/zip/ZipEntry;)Ljava/nio/file/attribute/FileTime;",
                false,
              )
              return
            }

            val isSuperSetter =
              opcode == Opcodes.INVOKESPECIAL &&
                owner == "java/util/zip/ZipEntry" &&
                (methodName == "setLastModifiedTime" ||
                  methodName == "setLastAccessTime" ||
                  methodName == "setCreationTime") &&
                methodDescriptor == "(Ljava/nio/file/attribute/FileTime;)Ljava/util/zip/ZipEntry;"

            if (isSuperSetter) {
              super.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                compatOwner,
                methodName,
                "(Ljava/util/zip/ZipEntry;Ljava/nio/file/attribute/FileTime;)Ljava/util/zip/ZipEntry;",
                false,
              )
              return
            }

            super.visitMethodInsn(opcode, owner, methodName, methodDescriptor, isInterface)
          }
        }
      }
    }
  }
}

androidComponents {
  onVariants { variant ->
    variant.instrumentation.transformClassesWith(
      CommonsCompressZipEntryCompatFactory::class.java,
      InstrumentationScope.ALL,
    ) {}
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
  }
}

composeCompiler {
  includeSourceInformation = false
  includeTraceMarkers = false
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

// Exclude Maven AndroidAppProcess because :installerx-app-process provides com.rosan.app_process locally.
configurations.configureEach {
  exclude(group = "io.github.iamr0s", module = "AndroidAppProcess")
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(project(":orgpolicy"))
  implementation(project(":owndroid-app"))
  implementation(project(":exclave-app"))
  implementation(project(":installerx-app"))
  coreLibraryDesugaring(libs.android.desugar)

  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)
  // "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
