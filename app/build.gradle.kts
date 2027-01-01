import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "dev.sysmoon.harbour"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.sysmoon.harbour"
        minSdk = 28
        targetSdk = 35
        versionCode = System.getenv("HARBOUR_VERSION_CODE")?.toIntOrNull() ?: 71
        versionName = System.getenv("HARBOUR_VERSION") ?: "0.32.0"
    }

    // One fixed key, so every build installs over the last. It isn't in the repository: without it, builds use your own debug key.
    val key = rootProject.file("keystore/harbour-sideload.keystore")
    signingConfigs {
        create("sideload") {
            storeFile = key
            storePassword = "android"
            keyAlias = "harbour"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { if (key.exists()) signingConfig = signingConfigs.getByName("sideload") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (key.exists()) "sideload" else "debug")
        }
    }

    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // What both of them test with.
    sourceSets["test"].kotlin.srcDir("../testing")
    sourceSets["test"].resources.srcDir("../core/src/test/resources")
    testOptions.unitTests.isIncludeAndroidResources = true
    testOptions.unitTests.all {
        // Google's own copy of Maven Central, for the Android the tests run on: Central turns GitHub's machines away when they are busy.
        it.systemProperty("robolectric.dependency.repo.id", "maven-central-mirror")
        it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        // Moonlight's native half, built for this machine: see testing/moonlight-here.sh.
        System.getenv("MOONLIGHT")?.let { where -> it.jvmArgs("-Djava.library.path=$where") }
        it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        // So a failure on GitHub says why in the log.
        it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        // GitHub shares them out between machines: -Ppart=1 and so on are the long ones, by how long they take, and "rest" is every other, so a new one is never left out.
        val parts = listOf(
            listOf("WatchingTest", "LivePlayerTest"),
            listOf("MusicScreensTest", "NightTest"),
            listOf("PlayerTest", "TellingTest", "DetailsTest", "LayoutsTest", "LibraryScreensTest", "SiloLiveTest"),
        )
        when (val part = providers.gradleProperty("part").orNull) {
            null -> Unit
            "rest" -> parts.flatten().forEach { name -> it.filter.excludeTestsMatching("*.$name") }
            else -> parts[part.toInt() - 1].forEach { name -> it.filter.includeTestsMatching("*.$name") }
        }
    }
    packaging.resources.excludes += setOf("org/bouncycastle/pqc/**", "META-INF/versions/**", "META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin", "META-INF/LICENSE.md")
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(project(":tv"))
    // Games from a PC: the streaming half of Moonlight.
    implementation(project(":moonlight"))
    // To ask it things.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Plays Home Assistant's camera streams, which Android's own player can't.
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    // And live TV by way of the VPN in Harbour channels, which Android's own connections can't be sent through one at a time.
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // To have YouTube's player send trailers in a form a TV can keep up with.
    implementation("androidx.webkit:webkit:1.12.1")
    // The line to Silo's phone app is kept private with a key and no certificate, which Android's own TLS can't do.
    implementation("org.bouncycastle:bctls-jdk18on:1.87")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Tested with the very one that's shipped: Robolectric brings a newer half of it, and the halves don't go together.
configurations.all { resolutionStrategy.eachDependency { if (requested.group == "org.bouncycastle") useVersion("1.87") } }
