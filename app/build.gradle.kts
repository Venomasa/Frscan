import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.frscan.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.frscan.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 26
        versionName = "2.0.0"

        // Frscan is strictly bilingual (English + Arabic); strip unused dependency locales.
        resourceConfigurations += listOf("en", "ar")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing must never change silently: Android refuses in-place upgrades
    // signed with a different certificate. The keystore is resolved explicitly from
    // local.properties (frscan.signing.*) and otherwise from the historical key at
    // <user.home>/.android/debug.keystore, independent of ANDROID_USER_HOME.
    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val releaseStoreFile = file(
        localProps.getProperty("frscan.signing.storeFile")
            ?: "${System.getProperty("user.home")}/.android/debug.keystore"
    )

    signingConfigs {
        create("release") {
            storeFile = releaseStoreFile
            storePassword = localProps.getProperty("frscan.signing.storePassword") ?: "android"
            keyAlias = localProps.getProperty("frscan.signing.keyAlias") ?: "androiddebugkey"
            keyPassword = localProps.getProperty("frscan.signing.keyPassword") ?: "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
            // Tesseract ships native libraries; release APKs only carry the ARM builds
            // phones use (debug builds keep x86/x86_64 for emulators).
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // compileSdk is pinned to 34; the newest AndroidX releases require compileSdk 35+,
        // so "newer version available" notices are informational, not actionable.
        disable += "GradleDependency"
        // The navigation artifact ships a lint.jar built for an older lint API.
        disable += "ObsoleteLintCustomCheck"
        // Frscan is distributed as a single APK (GitHub Releases), never as an App Bundle,
        // and release builds intentionally carry ARM ABIs only (phones; no Chrome OS x86).
        disable += "AppBundleLocaleChanges"
        disable += "ChromeOsAbiSupport"
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = false
    }

    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "DebugProbesKt.bin",
                "okhttp3/internal/publicsuffix/**"
            )
        }
        // Compress the bundled OCR native libraries inside the APK: Frscan ships as a direct
        // GitHub download, so download size matters more than the one-time extraction on install.
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Fail fast instead of letting the build tools generate a fresh key (which would
// make every existing installation unable to update).
tasks.matching { it.name == "packageRelease" }.configureEach {
    doFirst {
        val store = android.signingConfigs.getByName("release").storeFile
        check(store != null && store.exists()) {
            "Release keystore not found at ${store?.absolutePath}. Restore the original keystore " +
                "or set frscan.signing.* in local.properties."
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.2")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20240303")
}
