plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:common"))
    api(libs.okhttp)
    implementation(project(":core:files"))
    testImplementation(libs.junit)
}
