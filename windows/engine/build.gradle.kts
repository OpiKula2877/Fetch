plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
    alias(libs.plugins.ksp)
}

// The phone's own sources, compiled once more for Windows. Files that only make sense on a phone stay out,
// and src/main has their Windows counterpart under the same name. src/android stands in for the few
// parts of Android the rest of them touch.
val shared = listOf(
    "core/database", "core/datastore", "core/data", "core/designsystem", "core/qr", "core/call",
    "feature/intro", "feature/onboarding", "feature/home", "feature/conversation", "feature/stories", "feature/contacts",
    "feature/servers", "feature/calls", "feature/settings", "feature/lock",
)
val phoneOnly = listOf(
    "**/core/database/FetchDatabase.kt",
    "**/core/data/KeyVault.kt",
    "**/core/data/AudioFiles.kt",
    "**/core/data/FilmFiles.kt",
    "**/core/data/UpdateRepository.kt",
    "**/core/designsystem/AppIcons.kt",
    "**/core/designsystem/Fonts.kt",
    "**/core/designsystem/Device.kt",
    "**/core/designsystem/Sheet.kt",
    "**/core/designsystem/MusicPicker.kt",
    "**/core/designsystem/Clock.kt",
    "**/core/qr/Qr.kt",
    "**/core/call/CallAudio.kt",
    "**/core/call/RtcEngine.kt",
    "**/core/call/RtcPipes.kt",
    "**/feature/calls/VideoView.kt",
    "**/feature/conversation/RoundCamera.kt",
    "**/feature/conversation/SnapCamera.kt",
    "**/feature/conversation/Film.kt",
    "**/feature/conversation/Desk.kt",
    "**/feature/conversation/Screenshots.kt",
    "**/feature/home/BatteryCard.kt",
    "**/feature/lock/Biometrics.kt",
    "**/feature/settings/Icons.kt",
    "**/feature/settings/Devices.kt",
    "**/feature/onboarding/LinkPhone.kt",
    "**/feature/intro/IntroHaptics.kt",
    "**/feature/intro/IntroScreen.kt",
    "**/feature/intro/CrtEffect.kt",
)

// A copy rather than the folders themselves: leaving a file out by name would leave out its Windows counterpart too.
val sharedSources by tasks.registering(Sync::class) {
    shared.forEach { from(rootProject.file("$it/src/main/kotlin")) }
    exclude(phoneOnly)
    duplicatesStrategy = DuplicatesStrategy.FAIL
    into(layout.buildDirectory.dir("shared"))
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
        )
    }
    sourceSets.main {
        kotlin.srcDir("src/android/kotlin")
        kotlin.srcDir(sharedSources)
    }
}

tasks.matching { it.name.startsWith("ksp") }.configureEach { dependsOn(sharedSources) }

ksp {
    arg("room.schemaLocation", rootProject.file("core/database/schemas").path)
    arg("room.generateKotlin", "true")
}

// The one place that says which version this is.
tasks.processResources {
    val version = providers.gradleProperty("fetch.version")
    inputs.property("version", version)
    val out = destinationDir
    doLast { File(out, "fetch-version.txt").writeText(version.get()) }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    api(project(":core:crypto"))
    api(project(":core:nostr"))
    api(project(":core:protocol"))
    api(compose.desktop.currentOs)
    api(compose.material3)
    api(libs.lifecycle.desktop.compose)
    api(libs.lifecycle.desktop.viewmodel)
    api(libs.navigation.desktop)
    api(libs.androidx.room.runtime)
    api(libs.androidx.datastore.preferences.core)
    api(libs.kotlinx.coroutines.swing)
    api(libs.dagger)
    ksp(libs.dagger.compiler)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlite.mc)
    api(libs.zxing.core)
    api(libs.jna.platform)
    api(libs.webrtc.desktop)
    runtimeOnly(variantOf(libs.webrtc.desktop) { classifier("windows-x86_64") })
    api(libs.ffmpeg)
    api(libs.javacpp)
    runtimeOnly(variantOf(libs.ffmpeg) { classifier("windows-x86_64") })
    runtimeOnly(variantOf(libs.javacpp) { classifier("windows-x86_64") })
}
