pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
rootProject.name = "proveit"
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
include("core", "desktop")
// Android needs Google's build tools. Without them the rest still builds.
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include("android")
