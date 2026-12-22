// Sessions, storage and syncing, with no screens. Plain JVM code, so that Android,
// Linux and Windows can all use it. The counterpart of ios/ProveitCore.
plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    api("androidx.sqlite:sqlite:2.7.1") // only the interface: each app brings its own SQLite
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    testImplementation(kotlin("test"))
    testImplementation("androidx.sqlite:sqlite-bundled-jvm:2.7.1")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
