// The app for Linux and Windows. The Mac app is in Swift.
import java.security.MessageDigest
import java.util.zip.ZipFile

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
    // Calls Windows' own functions. Apache licence. Does nothing on Linux.
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    testImplementation(kotlin("test"))
}

// Windows has no ffmpeg, so the app brings its own, as a program next to it. GPL 3.
val ffmpegVersion = "9.1"
val bundled = layout.buildDirectory.dir("bundled")
val fetchFfmpeg = tasks.register("fetchFfmpeg") {
    val out = bundled.map { it.dir("windows") }; val zip = temporaryDir.resolve("ffmpeg.zip")
    val from = "https://github.com/GyanD/codexffmpeg/releases/download/$ffmpegVersion/ffmpeg-$ffmpegVersion-essentials_build.zip"
    inputs.property("from", from); outputs.dir(out)
    doLast {
        uri(from).toURL().openStream().use { i -> zip.outputStream().use { i.copyTo(it) } }
        val sum = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
        check(sum == "b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd") { "not the ffmpeg that was checked: $sum" }
        val names = mapOf("bin/ffmpeg.exe" to "ffmpeg.exe", "LICENSE" to "ffmpeg-LICENSE.txt", "README.txt" to "ffmpeg-README.txt")
        ZipFile(zip).use { z ->
            for ((inside, name) in names) z.getInputStream(z.getEntry("ffmpeg-$ffmpegVersion-essentials_build/$inside")).use { i -> out.get().file(name).asFile.outputStream().use { i.copyTo(it) } }
        }
        zip.delete()
    }
}

compose.desktop.application {
    mainClass = "proveit.desktop.MainKt"
    jvmArgs("--enable-native-access=ALL-UNNAMED") // SQLite and the drawing are native code
    // One folder with the app and the Java it needs. scripts/linux puts it in the menu.
    nativeDistributions { packageName = "proveit"; packageVersion = "1.0.0"; modules("jdk.unsupported", "jdk.security.auth", "java.xml")
        targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
        appResourcesRootDir.set(bundled)
        windows {
            iconFile.set(project.file("windows/proveit.ico"))
            perUserInstall = true // needs no administrator
            menu = true
            upgradeUuid = "0C061B0B-F986-4F77-8DD8-2A629B482548" // never change it: a newer version replaces the older one by it
        }
    }
}

if ("windows" in system) {
    tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(fetchFfmpeg) }
    tasks.test { dependsOn(fetchFfmpeg); systemProperty("compose.application.resources.dir", bundled.get().dir("windows").asFile.path) }
}

tasks.test {
    useJUnitPlatform()
    // Pictures of the screens are drawn here, without opening a window.
    systemProperty("pictures", layout.buildDirectory.dir("pictures").get().asFile.path)
    systemProperty("design", rootDir.resolve("../design").path)
    systemProperty("java.awt.headless", "true")
}
