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
