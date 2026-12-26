import java.security.MessageDigest
import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.abdo.racing.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.abdo.racing.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // No keystore or signing password lives in the repo. Test builds use
    // the machine's debug key; a real release key is supplied outside Git
    // when Abdo decides on distribution.
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // 2 GB box: the test worker and Gradle share the machine, and a
            // 1400m worker gets OOM-killed (exit 137) before the suite ends.
            it.maxHeapSize = "620m"
            it.maxParallelForks = 1
            it.forkEvery = 0
            it.systemProperty("shots.dir", System.getProperty("shots.dir") ?: "/tmp/shots")
            it.systemProperty("shots.screens", System.getProperty("shots.screens") ?: "")
            it.systemProperty("shots.model", System.getProperty("shots.model") ?: "")
            it.systemProperty("shots.quality", System.getProperty("shots.quality") ?: "")
            it.systemProperty("audio.dir", System.getProperty("audio.dir") ?: "/tmp/audio")
            it.testLogging { events("failed", "skipped") }
        }
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(project(":render"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// --- Res pack decode -----------------------------------------------------
// Fonts and launcher icons travel in the repo as base64 under app/res-pack/
// (push tooling is text-only, same route as assets/pack for GLB models).
// Decode them into src/main/res/ before building so a plain clone builds
// with the real fonts/icons. SHA-256 from the manifest is verified per file.
val decodeResPack by tasks.registering {
    val packDir = file("res-pack")
    inputs.dir(packDir)
    doLast {
        val manifestFile = File(packDir, "manifest.json")
        if (!manifestFile.exists()) return@doLast
        val text = manifestFile.readText()
        val entry = Regex(
            """"path":\s*"([^"]+)",\s*"bytes":\s*(\d+),\s*"sha256":\s*"([0-9a-f]+)",\s*"chunks":\s*\[([^\]]*)\]"""
        )
        for (m in entry.findAll(text)) {
            val (path, bytes, sha, chunksRaw) = m.destructured
            val chunks = Regex(""""([^"]+)"""").findAll(chunksRaw)
                .map { it.groupValues[1] }.toList()
            val b64 = chunks.joinToString("") {
                File(packDir, it).readText().trim()
            }
            val data = Base64.getDecoder().decode(b64)
            require(data.size.toLong() == bytes.toLong()) {
                "res pack size mismatch: $path"
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(data).joinToString("") { "%02x".format(it) }
            require(digest == sha) { "res pack sha256 mismatch: $path" }
            val out = rootProject.file(path)
            out.parentFile.mkdirs()
            out.writeBytes(data)
        }
    }
}
tasks.matching { it.name.startsWith("pre") && it.name.endsWith("Build") }
    .configureEach { dependsOn(decodeResPack) }
