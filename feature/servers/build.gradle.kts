plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.servers"
}

dependencies {
    implementation(project(":core:call"))
    implementation(project(":core:qr"))
}
