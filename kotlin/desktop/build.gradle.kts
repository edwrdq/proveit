// The app for Linux, and later Windows. The Mac app is in Swift.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// Design, model and people, the same source files as in the Android app.
kotlin.sourceSets.main { kotlin.srcDir("../ui") }

// Fonts, wordmark and pen circles are the same files that the iPhone app uses.
sourceSets.main { resources { srcDir("../../ios/Fonts"); srcDir("../../design"); srcDir("../../ios/App/Assets.xcassets/AppIcon.appiconset"); exclude("screens/**", "Contents.json") } }

val system = System.getProperty("os.name").lowercase().let { if ("win" in it) "windows" else if ("mac" in it) "macos" else "linux" } +
    if (System.getProperty("os.arch") in listOf("aarch64", "arm64")) "-aarch64" else "-x86_64"

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation("androidx.sqlite:sqlite-bundled-jvm:2.7.1")
    // Asks the desktop for permission to film the screen. MIT licence.
    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17") // its log goes nowhere
    // WebRTC, for voice chat. Apache licence. The native part is for the computer that builds, like Compose's.
    implementation("dev.onvoid.webrtc:webrtc-java:1.0.2")
    runtimeOnly("dev.onvoid.webrtc:webrtc-java:1.0.2:$system")
    testImplementation(kotlin("test"))
}

compose.desktop.application {
    mainClass = "proveit.desktop.MainKt"
    jvmArgs("--enable-native-access=ALL-UNNAMED") // SQLite and the drawing are native code
    // One folder with the app and the Java it needs. scripts/linux puts it in the menu.
    nativeDistributions { packageName = "proveit"; packageVersion = "1.0.0"; modules("jdk.unsupported", "jdk.security.auth", "java.xml") }
}

tasks.test {
    useJUnitPlatform()
    // Pictures of the screens are drawn here, without opening a window.
    systemProperty("pictures", layout.buildDirectory.dir("pictures").get().asFile.path)
    systemProperty("design", rootDir.resolve("../design").path)
    systemProperty("java.awt.headless", "true")
}
