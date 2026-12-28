plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:common"))
    api(libs.okhttp)
    testImplementation(libs.junit)
}

tasks.test {
    // Arabic file names need a UTF-8 file system encoding on the build machine.
    environment("LANG", "C.UTF-8")
    maxHeapSize = "512m"
}
