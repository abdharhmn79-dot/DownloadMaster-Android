plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:common"))
    // RAR extraction only (up to RAR4). UnRar licence: may not be used to create RAR archives.
    implementation(libs.junrar)
    testImplementation(libs.junit)
}

tasks.test {
    environment("LANG", "C.UTF-8")
}
