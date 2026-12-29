plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * 1.2: el reloj imprime directo con el MISMO motor del teléfono (no una copia a mano):
 * estos archivos de :app se copian aquí antes de compilar, con su paquete original.
 * No dependen de nada más de la app (ni de sus recursos).
 */
val motorDir = layout.buildDirectory.dir("generated/motor")
val copiarMotor = tasks.register<Sync>("copiarMotor") {
    from(rootProject.file("app/src/main/java/mx/jorge/cornucopia")) {
        include(
            "PrinterLink.kt", "PrintSession.kt", "DirectLabels.java", "Recipes.kt", "PrintSettings.kt",
            "PrinterProfile.kt", "PrinterStatusStore.kt", "LabelRenderer.kt", "Code128.kt",
            "Code128Codec.java", "BarcodeKind.java", "Ean13Codec.java",
        )
    }
    into(motorDir.map { it.dir("mx/jorge/cornucopia") })
}
tasks.named("preBuild") { dependsOn(copiarMotor) }

android {
    namespace = "mx.jorge.cornucopia.reloj"
    compileSdk = 35

    defaultConfig {
        // Mismo applicationId y misma llave que Cornucopia del teléfono: Wear OS solo deja
        // que se hablen (catálogo, impresiones) dos apps con el mismo nombre y la misma firma.
        applicationId = "mx.jorge.cornucopia"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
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

    sourceSets {
        getByName("main") {
            java.srcDir(motorDir.get().asFile)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
                it.testLogging {
                    events("passed", "failed", "skipped")
                    showStandardStreams = true
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }
}

dependencies {
    // 1.2: conexión Bluetooth con la NIIMBOT (el mismo controlador del teléfono).
    implementation(project(":niimbot-driver"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("com.google.zxing:core:3.5.4")
    // BUSCAR: la entrada del sistema del reloj (voz, teclado o escritura a mano).
    implementation("androidx.wear:wear-input:1.1.0")
    // Mosaico (tile) REPETIR / CATÁLOGO.
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.wear.tiles:tiles-renderer:1.4.1")
}
