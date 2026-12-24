plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.conversation"
}

dependencies {
    implementation(project(":core:call"))
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
}
