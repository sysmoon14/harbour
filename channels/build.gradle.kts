import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Harbour's channel list, on a server. It's made by the very code the TVs use, compiled from ../tv where it is, so there is one set of
// rules and not two. What that code wants from Android is little, and src/standins has it.
plugins {
    kotlin("jvm") version "2.1.0"
    kotlin("plugin.serialization") version "2.1.0"
    id("com.google.devtools.ksp") version "2.1.0-1.0.29"
    application
}

// Room has one of its classes on Android only. What takes its place is in src/standins, and it's put in as the code is copied here.
val swaps = mapOf(
    "import androidx.room.InvalidationTracker" to "import androidx.room.Watcher\nimport androidx.room.addObserver\nimport androidx.room.removeObserver",
    "InvalidationTracker.Observer(" to "Watcher(",
)
val shared by tasks.registering(Sync::class) {
    inputs.property("swaps", swaps)
    from("../tv/src/main/java") {
        // The one file that is different here (ServerDatabase.kt): a server's database has never been any of the older versions.
        exclude("dev/sysmoon/harbour/tv/data/TvDatabase.kt")
        filter { line -> swaps.entries.fold(line) { l, (from, to) -> l.replace(from, to) } }
    }
    into(layout.buildDirectory.dir("shared"))
}

sourceSets {
    main { kotlin.srcDirs("src/standins/kotlin", shared) }
    test {
        kotlin.srcDirs("../tv/src/test/java", "../testing")
        kotlin.exclude("dev/sysmoon/harbour/tv/data/MigrationsTest.kt")
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    // The same entities and queries as on the TVs. This is the first Room that runs off Android.
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.sqlite:sqlite-bundled:2.5.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.datastore:datastore-preferences-core:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
    // Certificates to pretend with.
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}

// The way out through a VPN is a program of its own, in Go, and so is the VPN server that the tests pretend with. The container's own is
// built with it: see the Dockerfile.
val tunnel = layout.buildDirectory.dir("tunnel")
val buildTunnel by tasks.registering(Exec::class) {
    inputs.dir("tunnel")
    outputs.dir(tunnel)
    workingDir("tunnel")
    environment("CGO_ENABLED", "0")
    doFirst { tunnel.get().asFile.mkdirs() }
    commandLine("sh", "-c", "go build -trimpath -o ${tunnel.get().asFile}/tunnel . && go build -trimpath -o ${tunnel.get().asFile}/pretend ./pretend/run")
}
tasks.test {
    dependsOn(buildTunnel)
    systemProperty("tunnel", tunnel.get().asFile.path)
}
tasks.named<JavaExec>("run") { dependsOn(buildTunnel); environment("TUNNEL", tunnel.get().file("tunnel").asFile.path) }

application {
    applicationName = "channels"
    mainClass = "dev.sysmoon.harbour.channels.MainKt"
    // Room for a big provider's list and guide, and no more of the server than that. JAVA_OPTS can say otherwise.
    applicationDefaultJvmArgs = listOf("-Xmx768m", "-XX:+UseSerialGC", "-XX:+ExitOnOutOfMemoryError")
}

// The page looks and works like the TVs' own, and shares what those share.
tasks.processResources {
    from("../app/src/main/assets") {
        include("page.css", "page.js")
        into("page")
        filter { it.replace("The TV isn\\u2019t answering", "The server isn\\u2019t answering") }
    }
}
