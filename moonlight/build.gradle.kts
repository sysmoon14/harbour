import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("com.android.library")
}

/** Opus, OpenSSL and Expat, built by Moonlight's own authors for its Android app. Nothing else is accepted: the checksum is theirs. */
abstract class Libraries : DefaultTask() {
    @get:Input abstract val address: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val into: DirectoryProperty

    @TaskAction fun fetch() {
        val bytes = URI(address.get()).toURL().openStream().use { it.readBytes() }
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(sum == sha256.get()) { "What came from ${address.get()} isn't what was expected: $sum" }
        val root = into.get().asFile.canonicalFile
        root.deleteRecursively()
        ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { e ->
                val file = File(root, e.name).canonicalFile
                check(file.startsWith(root)) { "A file that would land somewhere else: ${e.name}" }
                file.parentFile.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

val libraries = layout.buildDirectory.dir("libraries")
val fetchLibraries = tasks.register<Libraries>("fetchLibraries") {
    address.set("https://github.com/moonlight-stream/moonlight-mobile-deps/releases/download/v4/moonlight-android-deps.zip")
    sha256.set("2452d0fdbd964dc13700583c7fca0252da77e5a835fd565701a6061b83579b4e")
    into.set(libraries)
}
tasks.matching { it.name.startsWith("configureNdkBuild") || it.name.startsWith("buildNdkBuild") }.configureEach { dependsOn(fetchLibraries) }

android {
    namespace = "com.limelight"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        externalNativeBuild { ndkBuild { arguments("LIBRARIES=" + libraries.get().asFile.path) } }
        // What televisions and the boxes under them have.
        ndk { abiFilters += setOf("armeabi-v7a", "arm64-v8a") }
    }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    implementation(project(":core"))
}
