plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "mx.jorge.cornucopia.ajuste"
    compileSdk = 35

    defaultConfig {
        // App aparte: se instala junto a Cornucopia y COD.
        applicationId = "mx.jorge.cornucopia.ajuste"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "0.4"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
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

dependencies {
    implementation(project(":niimbot-driver"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
