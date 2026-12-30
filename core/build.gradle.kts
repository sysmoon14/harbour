import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { kotlin("jvm") }

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    // Part of Android itself, so the app gets it from the TV.
    compileOnly("org.json:json:20251224")
    testImplementation("org.json:json:20251224")
    // For talking to Music Assistant as a speaker. The app ships it already, for Silo's phone app.
    compileOnly("org.bouncycastle:bcprov-jdk18on:1.87")
    testImplementation("org.bouncycastle:bcprov-jdk18on:1.87")
    testImplementation("junit:junit:4.13.2")
}
