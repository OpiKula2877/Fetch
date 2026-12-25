import java.util.Properties

plugins {
    alias(libs.plugins.fetch.android.application)
    alias(libs.plugins.fetch.android.compose)
    alias(libs.plugins.fetch.hilt)
}

// The release key lives outside the project; signing.properties says where. See signingConfigs below.
val signing = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("signing.properties")).asText.orNull?.let { load(it.reader()) }
}

android {
    buildFeatures.buildConfig = true
    namespace = "com.fetch.app"

    defaultConfig {
        applicationId = "com.fetch.messenger"
        versionCode = providers.gradleProperty("fetch.versionCode").get().toInt()
        versionName = providers.gradleProperty("fetch.version").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key, as in anybody else's checkout, the debug key is enough to try the build.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:data"))
    implementation(project(":core:call"))
    implementation(project(":core:datastore"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:intro"))
    implementation(project(":feature:onboarding"))
    implementation(project(":feature:home"))
    implementation(project(":feature:conversation"))
    implementation(project(":feature:stories"))
    implementation(project(":feature:contacts"))
    implementation(project(":feature:servers"))
    implementation(project(":feature:calls"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:lock"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.coroutines.android)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
