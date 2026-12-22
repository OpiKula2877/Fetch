plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.home"
}

dependencies {
    implementation(project(":core:call"))
}
