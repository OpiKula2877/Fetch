plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.desktop) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

// Fetches the tool that makes installers for Windows, once. It predates the configuration cache.
tasks.matching { it.name == "downloadWix" }.configureEach { notCompatibleWithConfigurationCache("asks for its project while it runs") }
