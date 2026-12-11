// Compiles the app's Android-free packages (model, net, pairing models) for a desktop JVM and tests them,
// including against the real Windows server code via tools/run-interop-test.sh.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val appSrc = rootProject.file("app/src/main/java")
sourceSets {
    main {
        kotlin.srcDir(appSrc)
        kotlin.include("com/deskdeck/app/net/**", "com/deskdeck/app/model/**", "com/deskdeck/app/data/PairingModels.kt")
    }
    test {
        kotlin.srcDir(rootProject.file("app/src/test/java"))
        kotlin.include("com/deskdeck/app/ModelTest.kt", "**/InteropTest.kt")
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    listOf("deskdeck.host.port", "deskdeck.host.codefile", "deskdeck.host.control").forEach { k ->
        project.findProperty(k)?.let { systemProperty(k, it.toString()) }
    }
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
