plugins {
    alias(libs.plugins.fetch.android.library)
    alias(libs.plugins.fetch.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fetch.core.data"
    // BouncyCastle ships duplicate licence files that would clash in the test APK.
    packaging { resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/LICENSE*", "META-INF/NOTICE*") }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    api(project(":core:protocol"))
    api(project(":core:nostr"))
    api(project(":core:database"))
    api(project(":core:datastore"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.turbine)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
