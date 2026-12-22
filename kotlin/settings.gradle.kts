pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
rootProject.name = "proveit"
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
include("core", "desktop")
