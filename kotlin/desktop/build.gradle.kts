// The app for Linux, and later Windows. The Mac app is in Swift.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// Fonts, wordmark and pen circles are the same files that the iPhone app uses.
sourceSets.main { resources { srcDir("../../ios/Fonts"); srcDir("../../design"); exclude("screens/**") } }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation("androidx.sqlite:sqlite-bundled-jvm:2.7.1")
    testImplementation(kotlin("test"))
}

compose.desktop.application { mainClass = "proveit.desktop.MainKt" }

tasks.test {
    useJUnitPlatform()
    // Pictures of the screens are drawn here, without opening a window.
    systemProperty("pictures", layout.buildDirectory.dir("pictures").get().asFile.path)
    systemProperty("design", rootDir.resolve("../design").path)
    systemProperty("java.awt.headless", "true")
}
