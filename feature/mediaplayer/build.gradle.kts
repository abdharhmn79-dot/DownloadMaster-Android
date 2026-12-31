plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.downloadmaster.feature.mediaplayer"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:files"))
    implementation(libs.androidx.core)
    implementation(libs.coroutines.android)
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
}
