// The Android app. Same screens as the iPhone app, on the same core as Linux.
plugins {
    id("com.android.application") // brings Kotlin along
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

android {
    namespace = "proveit.android"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "io.github.edwrdq.proveit"
        minSdk = 26 // Android 8, 2017
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro") }
        // The release, with a test key and allowed to talk to a test server on this computer. To see that shrinking broke nothing.
        create("trial") { initWith(getByName("release")); signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" }
    }
    sourceSets["trial"].apply { kotlin.directories += "src/release/kotlin"; res.directories += "src/debug/res"; manifest.srcFile("src/debug/AndroidManifest.xml") }
    sourceSets["main"].apply {
        // Design, model and people, the same source files as in the Linux app.
        kotlin.directories += "../ui"
        // Fonts, wordmark and pen circles are the same files that the iPhone app uses.
        assets.directories += "../../ios/Fonts"
        resources.directories += "../../design"
    }
    packaging { resources.excludes += "screens/**"; resources.excludes += "META-INF/{LICENSE*,NOTICE*,*.version,AL2.0,LGPL2.1}" }
    lint { disable += setOf("UseKtx", "ModifierParameter"); warningsAsErrors = false; abortOnError = true }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.sqlite:sqlite-bundled:2.7.1")
    for (part in listOf("camera2", "lifecycle", "view")) implementation("androidx.camera:camera-$part:1.7.0")
    // WebRTC, for voice chat. Apache licence.
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
