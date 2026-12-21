plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Pure Kotlin engine: no Android dependencies, so ui/ can render it any way
// (Compose Canvas, SurfaceView, OpenGL) and it stays unit-testable on the JVM.
kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
}

tasks.test {
    useJUnitPlatform()
}
