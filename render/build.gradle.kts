import java.security.MessageDigest
import java.util.Base64

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// render/ is Boda's Android 3D renderer module: race scene + garage car
// view (OpenGL ES 3.0). It is deliberately separate from engine/ so the
// engine stays pure Kotlin, device-free and JVM-unit-testable.
// ui/ (Compose) hosts this module's surface inside its screens and draws
// the frame/menus/HUD around it; it never draws the 3D scene itself.
android {
    namespace = "com.abdo.racing.render"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":engine"))
}

// --- Asset pack decode -------------------------------------------------
// Binary GLB models live in the repo as base64 chunks under assets/pack/
// (push tooling is text-only; see tools/pack_assets.py). Decode them into
// src/main/assets/models/ before building so a plain clone builds with
// the real models. SHA-256 from the manifest is verified per file.
val decodeAssetPack by tasks.registering {
    val packDir = rootProject.file("assets/pack")
    val outDir = file("src/main/assets/models")
    inputs.dir(packDir)
    outputs.dir(outDir)
    doLast {
        val manifestFile = File(packDir, "manifest.json")
        if (!manifestFile.exists()) return@doLast
        outDir.mkdirs()
        val text = manifestFile.readText()
        val entry = Regex(
            """"name":\s*"([^"]+)",\s*"bytes":\s*(\d+),\s*"sha256":\s*"([0-9a-f]+)",\s*"chunks":\s*\[([^\]]*)\]"""
        )
        for (m in entry.findAll(text)) {
            val (name, bytes, sha, chunksRaw) = m.destructured
            val chunks = Regex(""""([^"]+)"""").findAll(chunksRaw)
                .map { it.groupValues[1] }.toList()
            val b64 = chunks.joinToString("") {
                File(packDir, it).readText().trim()
            }
            val data = Base64.getDecoder().decode(b64)
            require(data.size.toLong() == bytes.toLong()) {
                "asset pack size mismatch: $name"
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(data).joinToString("") { "%02x".format(it) }
            require(digest == sha) { "asset pack sha256 mismatch: $name" }
            File(outDir, name).writeBytes(data)
        }
    }
}
tasks.matching { it.name.startsWith("pre") && it.name.endsWith("Build") }
    .configureEach { dependsOn(decodeAssetPack) }
