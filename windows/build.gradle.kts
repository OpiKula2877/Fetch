import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.HexFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

// The window around the shared screens. Everything the phone has too comes from :windows:engine.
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
}

// Bouncy Castle offers itself to all of Java as well, which takes a second at every start and is of no use to us.
// Its signature covers that offer, so both stay out.
val castle by configurations.creating { isTransitive = false }
val slimCastle by tasks.registering(Jar::class) {
    archiveBaseName = "bcprov-slim"
    from(provider { zipTree(castle.singleFile) }) { exclude("META-INF/MANIFEST.MF", "META-INF/BC*", "META-INF/services/java.security.Provider") }
    manifest { attributes("Multi-Release" to true) }
}
listOf("runtimeClasspath", "testRuntimeClasspath").forEach { configurations.named(it) { exclude(group = "org.bouncycastle") } }

dependencies {
    castle(libs.bouncycastle)
    runtimeOnly(files(slimCastle))
    implementation(project(":windows:engine"))
    implementation(compose.desktop.currentOs)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        mainClass = "com.fetch.windows.Start"
        jvmArgs("-Xmx1g", "-XX:+UseSerialGC", "-Dfile.encoding=UTF-8")
        // From FetchApp/app to the Fetch folder beside it, where HeadStart puts it. Nothing happens if it is not there.
        // Forward slashes, since the packager swallows the others.
        jvmArgs("-XX:SharedArchiveFile=\$APPDIR/../../Fetch/start-${providers.gradleProperty("fetch.version").get()}.jsa")
        // Everything reaches for its classes by name somewhere: Skia, WebRTC, FFmpeg, SQLite. Shrinking would only break them.
        buildTypes.release.proguard { isEnabled = false }
        nativeDistributions {
            appResourcesRootDir = layout.buildDirectory.dir("appResources")
            targetFormats(TargetFormat.Exe)
            packageName = "Fetch"
            packageVersion = providers.gradleProperty("fetch.version").get()
            description = "Fetch"
            vendor = "Fetch"
            copyright = "Fetch"
            modules("java.instrument", "java.management", "java.naming", "java.sql", "jdk.accessibility", "jdk.crypto.ec", "jdk.unsupported")
            windows {
                iconFile = file("fetch.ico")
                // For this user only, so nobody has to ask an administrator. It must not be %LOCALAPPDATA%\\Fetch: there lie the accounts.
                perUserInstall = true
                installationPath = "FetchApp"
                menu = true
                menuGroup = "Fetch"
                shortcut = true
                // Never change it: by this Windows knows that a new version replaces an old one.
                upgradeUuid = "6d1f3f0a-52c4-4c0e-9a57-0e6f0c1b7e42"
            }
        }
    }
}

tasks.test {
    maxHeapSize = "1g"
    testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    listOf("fetch.trace", "fetch.slow").forEach { name -> providers.systemProperty(name).orNull?.let { systemProperty(name, it) } }
    systemProperty("fetch.fakeMedia", "true")
}

/** For running the app or a test without going through Gradle: `java -cp @build/classpath.txt`. */
tasks.register("classpathFile") {
    val all = sourceSets.test.get().runtimeClasspath
    val out = layout.buildDirectory.file("classpath.txt")
    dependsOn(tasks.testClasses)
    inputs.files(all)
    outputs.file(out)
    doLast { out.get().asFile.writeText("\"" + all.files.joinToString(";") { it.path.replace('\\', '/') } + "\"") }
}

/** The classes a start takes, for HeadStart. A window comes up for a moment. */
val classList by tasks.registering(Exec::class) {
    val jars = files(tasks.jar, configurations.runtimeClasspath, sourceSets.test.map { it.output })
    val made = layout.buildDirectory.file("rehearsal/classes.txt").get().asFile
    val out = layout.buildDirectory.file("appResources/common/classes.lst").get().asFile
    val program = javaToolchains.launcherFor(project.the<JavaPluginExtension>().toolchain).get().executablePath.asFile
    inputs.files(jars)
    outputs.file(out)
    workingDir = made.parentFile
    commandLine(program.path, "-Dfetch.home=${File(made.parentFile, "home")}", "-Dfetch.nointro=1", "-Dfetch.fakeMedia=true", "-XX:DumpLoadedClassList=$made", "@jars.txt", "com.fetch.windows.Rehearsal")
    // A command line has no room for eighty paths.
    doFirst { made.parentFile.mkdirs(); File(made.parentFile, "jars.txt").writeText("-cp \"" + jars.files.joinToString(";") { it.path.replace('\\', '/') } + "\"") }
    doLast {
        // Java 17 writes lines that it can't read again when they are longer than this.
        val lines = made.readLines().filter { it.length < 4_000 }
        check(lines.size > 8_000) { "The rehearsal got to ${lines.size} classes only" }
        out.apply { parentFile.mkdirs() }.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(classList) }

/**
 * The installer as people get it, signed for the updater, in windows/dist. The key lies next to the one for Android,
 * outside of the project.
 */
tasks.register("installer") {
    dependsOn("packageExe")
    val version = providers.gradleProperty("fetch.version").get()
    val made = layout.buildDirectory.file("compose/binaries/main/exe/Fetch-$version.exe").get().asFile
    val dist = layout.projectDirectory.dir("dist").asFile
    val places = rootProject.layout.projectDirectory.file("signing.properties").asFile
    doLast {
        val setup = File(dist, "Fetch-$version-setup.exe")
        made.copyTo(setup, overwrite = true)
        val store = Properties().apply { places.inputStream().use(::load) }.getProperty("storeFile")
        val secret = HexFormat.of().parseHex(File(File(store).parentFile, "windows-update.key").readText().trim())
        val sum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(setup.readBytes()))
        val key = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(HexFormat.of().parseHex("302e020100300506032b657004220420") + secret))
        val proof = Signature.getInstance("Ed25519").run { initSign(key); update("fetch-windows-v1|$version|$sum".toByteArray()); sign() }
        File(dist, "Fetch-$version-setup.exe.sig").writeText(HexFormat.of().formatHex(proof))
        println("${setup.name} ${setup.length()} bytes, sha256 $sum")
    }
}
