plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tapfriends.bot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tapfriends.bot"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
    }

    // One committed keystore so every CI build can upgrade the previous one
    // (runner-generated debug keystores differ per build -> UPDATE_INCOMPATIBLE)
    signingConfigs {
        getByName("debug") {
            storeFile = file("../tapfriends-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
