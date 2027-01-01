plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.elmoshy.aespeaker"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.elmoshy.aespeaker.v2"
        minSdk = 26
        targetSdk = 34
        versionCode = 20001
        versionName = "2.0.1"
    }

    signingConfigs {
        create("release") {
            val path = System.getenv("AESPEAKER_KEYSTORE")
            if (path != null && file(path).exists()) {
                storeFile = file(path)
                storePassword = System.getenv("AESPEAKER_STORE_PASSWORD")
                keyAlias = System.getenv("AESPEAKER_KEY_ALIAS")
                keyPassword = System.getenv("AESPEAKER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            val release = signingConfigs.getByName("release")
            signingConfig = if (release.storeFile != null) release else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
// Zero external dependencies: pure Android SDK + Kotlin stdlib.
