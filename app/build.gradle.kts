plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tuk28.tapclip"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tuk28.tapclip"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // Fixed key so every new version installs over the previous one.
    signingConfigs {
        create("release") {
            storeFile = file("tapclip.keystore")
            storePassword = "tapclip"
            keyAlias = "tapclip"
            keyPassword = "tapclip"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
