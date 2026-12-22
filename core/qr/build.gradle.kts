plugins {
    alias(libs.plugins.fetch.android.library)
    alias(libs.plugins.fetch.android.compose)
}

android {
    namespace = "com.fetch.core.qr"
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.zxing.core)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
}
