plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.theguy.jahidaim"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.theguy.jahidaim"
        minSdk = 28
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Debug-signed only: this ships no offsets, so there is nothing here
    // worth a release key yet. Add your own signingConfig once offsets.json
    // is actually filled in and you want a release build.
    buildTypes {
        debug {
            isMinifyEnabled = false
        }
    }

    // reader_arm64 is produced by the CI workflow's native-build job and
    // copied into src/main/assets before this build runs (see
    // .github/workflows/build.yml). A local build must do the same: compile native/reader/reader.cpp with the NDK (see README), or just place a reader_arm64 binary
    // in app/src/main/assets yourself.
}

dependencies {
    // org.json is already on the Android platform classpath; nothing to add.
}
