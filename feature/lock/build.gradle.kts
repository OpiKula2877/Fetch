plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.lock"
}

dependencies {
    implementation(libs.androidx.biometric)
}
