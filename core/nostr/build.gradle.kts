plugins {
    alias(libs.plugins.fetch.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:crypto"))
    api(project(":core:common"))
    api(project(":core:model"))
    api(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)
}
