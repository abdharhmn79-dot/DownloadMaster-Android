plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:security"))
    api(libs.coroutines.core)
    api(libs.javax.inject)
    testImplementation(libs.junit)
}
