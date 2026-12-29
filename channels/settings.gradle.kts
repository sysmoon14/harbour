// A build of its own: the container needs no Android SDK, and nothing in here can change the app.
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "harbour-channels"
