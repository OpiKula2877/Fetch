plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.conversation"
}

dependencies {
    implementation(project(":core:call"))
}
