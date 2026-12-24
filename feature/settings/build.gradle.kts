plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.settings"
}

dependencies {
    implementation(project(":core:call"))
    implementation(project(":core:qr"))
}
