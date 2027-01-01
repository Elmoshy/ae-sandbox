plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.sandbox.ae"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sandbox.ae"
        minSdk = 26
        targetSdk = 34
        versionCode = 100000
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            val path = System.getenv("AESANDBOX_KEYSTORE")
            if (path != null && file(path).exists()) {
                storeFile = file(path)
                storePassword = System.getenv("AESANDBOX_STORE_PASSWORD")
                keyAlias = System.getenv("AESANDBOX_KEY_ALIAS")
                keyPassword = System.getenv("AESANDBOX_KEY_PASSWORD")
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
