plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.contacts"
}

dependencies {
    implementation(project(":core:qr"))
}
