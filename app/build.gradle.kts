plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "mx.jorge.cornucopia"
    compileSdk = 35

    defaultConfig {
        // Distinto de COD (mx.jorge.codt1): ambas apps se instalan a la vez.
        applicationId = "mx.jorge.cornucopia"
        minSdk = 29
        targetSdk = 35
        versionCode = 18
        versionName = "1.12.1"
    }

    signingConfigs {
        // Llave de depuración fija para que cada APK nuevo se instale encima del
        // anterior sin desinstalar (y sin perder el historial de pruebas).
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
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.zxing:core:3.5.4")
}
