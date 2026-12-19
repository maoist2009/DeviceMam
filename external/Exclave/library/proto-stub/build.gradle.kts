plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.protobuf)
}

dependencies {
    protobuf(project(":exclave-proto"))
    api(libs.protobuf.java)
}

android {
    namespace = "com.github.exclavenetwork.exclave.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:4.36.2"
    }
    generateProtoTasks {
        all().forEach {
            it.plugins {
                create("java")
            }
        }
    }
}
