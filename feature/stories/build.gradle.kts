plugins {
    alias(libs.plugins.fetch.android.feature)
}

android {
    namespace = "com.fetch.feature.stories"
}

dependencies {
    // The camera.
    implementation(project(":feature:conversation"))
}
