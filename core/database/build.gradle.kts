plugins {
    alias(libs.plugins.fetch.android.library)
    alias(libs.plugins.fetch.hilt)
}

android {
    namespace = "com.fetch.core.database"
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.room.runtime)
    api(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
}
