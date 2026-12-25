pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Fetch"

include(":app")
include(":core:model")
include(":core:common")
include(":core:crypto")
include(":core:nostr")
include(":core:protocol")
include(":core:database")
include(":core:datastore")
include(":core:data")
include(":core:designsystem")
include(":core:qr")
include(":core:call")
include(":feature:intro")
include(":feature:onboarding")
include(":feature:home")
include(":feature:conversation")
include(":feature:stories")
include(":feature:contacts")
include(":feature:servers")
include(":feature:calls")
include(":feature:settings")
include(":feature:lock")
include(":windows")
include(":windows:engine")
