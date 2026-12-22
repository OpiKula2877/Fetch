plugins {
    alias(libs.plugins.fetch.android.library)
    alias(libs.plugins.fetch.android.compose)
}

android {
    namespace = "com.fetch.core.designsystem"
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
}
