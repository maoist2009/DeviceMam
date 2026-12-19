plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.rosan.hidden_api"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
}
