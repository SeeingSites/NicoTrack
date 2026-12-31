plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    // The Android plugin compiles Kotlin itself, with the version on the classpath: this line puts
    // the one from settings.gradle.kts there, so it matches the Compose compiler's.
    id("org.jetbrains.kotlin.jvm") apply false
}

// Release signing key, from the environment (the Release workflow decodes it from repository
// secrets). Without it the release build is left unsigned and CI publishes debug builds instead.
val releaseKeystore: String? = System.getenv("ANDROID_KEYSTORE_FILE")
    ?.takeIf { it.isNotBlank() && file(it).exists() }

android {
    namespace = "com.nicotrack.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.nicotrack.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Phone–watch sync code shared with the wear module.
    sourceSets["main"].kotlin.directories.add("../shared/src")

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // Material 3 no longer brings the icons in.
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")

    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
