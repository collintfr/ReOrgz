import java.util.Properties
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// A release passes its version. Any other build uses the version of the last release.
val appVersion = (providers.gradleProperty("releaseVersion").orNull ?: providers.exec {
    commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v*")
    isIgnoreExitValue = true
}.standardOutput.asText.get()).trim().removePrefix("v").ifEmpty { "0.2.0" }

/** Compiles the Rust code. Cargo finds out by itself what changed, and Gradle keeps the results. */
abstract class Cargo : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal abstract val folder: DirectoryProperty

    /** The Rust code, and the lock file that sets the version of the compiler. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val source: ConfigurableFileCollection

    protected fun run(vararg command: String) {
        exec.exec {
            workingDir(folder)
            commandLine(*command)
        }
    }
}

/** Writes the Kotlin code that calls Rust, and builds the library for tests on this computer. */
@CacheableTask
abstract class RustForKotlin : Cargo() {
    @get:OutputDirectory abstract val kotlin: DirectoryProperty
    @get:OutputDirectory abstract val library: DirectoryProperty

    @TaskAction fun build() {
        run("cargo", "build", "--release", "--quiet", "--locked", "-p", "phone", "--features", "bindings")
        val built = folder.file("target/release/${System.mapLibraryName("reorgz")}").get().asFile
        run("target/release/bindings", "generate", built.path, "--language", "kotlin", "--no-format", "--out-dir", kotlin.get().asFile.path)
        built.copyTo(library.file(built.name).get().asFile, overwrite = true)
    }
}

/** Builds the server that runs Thoughty, so that the tests can connect the app to the real one. */
@CacheableTask
abstract class ServerForTests : Cargo() {
    @get:OutputDirectory abstract val program: DirectoryProperty

    @TaskAction fun build() {
        run("cargo", "build", "--quiet", "--locked", "-p", "server")
        folder.file("target/debug/reorgz-server").get().asFile.let { it.copyTo(program.file(it.name).get().asFile, overwrite = true).setExecutable(true) }
    }
}

/** Builds the library for phones. */
@CacheableTask
abstract class RustForPhones : Cargo() {
    @get:Input abstract val processors: ListProperty<String>
    @get:OutputDirectory abstract val libraries: DirectoryProperty

    @TaskAction fun build() {
        val targets = processors.get().flatMap { listOf("-t", it) }.toTypedArray()
        val minSdk = "31"
        run("cargo", "ndk", *targets, "-P", minSdk, "-o", libraries.get().asFile.path, "build", "--release", "--quiet", "--locked", "-p", "phone")
    }
}

fun Cargo.rustCode() {
    folder = rootProject.layout.projectDirectory.dir("rust")
    source.from(rootProject.fileTree("rust") { include("Cargo.*", "*/Cargo.toml", "*/uniffi.toml", "orgzly/src/**", "rules/src/**", "phone/src/**") }, rootProject.file("flake.lock"))
}

val rustForKotlin = tasks.register<RustForKotlin>("rustForKotlin") {
    rustCode()
    kotlin = layout.buildDirectory.dir("generated/rust/kotlin")
    library = layout.buildDirectory.dir("rust/computer")
}

val serverForTests = tasks.register<ServerForTests>("serverForTests") {
    rustCode()
    source.from(rootProject.fileTree("rust/server/src"))
    program = layout.buildDirectory.dir("rust/server")
}

androidComponents.onVariants { variant ->
    val phones = tasks.register<RustForPhones>("rustForPhones${variant.name.replaceFirstChar(Char::uppercase)}") {
        rustCode()
        // The emulator uses x86_64.
        processors = if (variant.buildType == "debug") listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(phones, RustForPhones::libraries)
    variant.sources.kotlin?.addGeneratedSourceDirectory(rustForKotlin, RustForKotlin::kotlin)
}

android {
    namespace = "com.collintfr.reorgz"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.collintfr.reorgz"
        minSdk = 31
        targetSdk = 36
        // 1.2.3 becomes 1002003, so that a later version always has a higher number.
        versionCode = appVersion.split(".").fold(0) { code, part -> code * 1000 + part.toInt() }
        versionName = appVersion
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signing.isNotEmpty()) create("personal") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            // The emulator uses x86_64.
            ndk { abiFilters += "x86_64" }
            signingConfigs.findByName("personal")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("personal")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // The screens and the sync code that the desktop app has too.
    sourceSets { named("main") { kotlin.directories += rootProject.file("shared/src/kotlin").path } }
    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "plugin.properties", "OSGI-INF/**", "about.html",
            )
        }
    }
    androidResources { noCompress += "tflite" }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                it.maxParallelForks = 2
                // The tests call the Rust code too.
                it.inputs.files(rustForKotlin.map { rust -> rust.library })
                it.inputs.files(serverForTests.map { server -> server.program })
                it.systemProperty("server", layout.buildDirectory.file("rust/server/reorgz-server").get().asFile.path)
                it.systemProperty("jna.library.path", layout.buildDirectory.dir("rust/computer").get().asFile.path)
                // Android's cleaner frees Rust memory. Here, it is Java's own cleaner, which is closed by default.
                it.jvmArgs("--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED")
                it.environment("LC_ALL", "C.UTF-8")
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                listOf("live.agent", "live.jobs", "live.only").forEach { name -> it.systemProperty(name, System.getProperty(name) ?: "") }
                it.systemProperty("screenshots", System.getProperty("screenshots") ?: "")
                it.testLogging.showStandardStreams = System.getProperty("live.agent") != null
            }
        }
    }
    lint {
        abortOnError = true
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

dependencies {
    // Calls the Rust code.
    implementation(variantOf(libs.jna) { artifactType("aar") })
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.work)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.okhttp.tls)
    implementation(libs.okhttp.digest)
    implementation(libs.jgit)
    implementation(libs.jgit.ssh) { exclude(group = "org.apache.sshd", module = "sshd-sftp") }

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)
    implementation(libs.zxing.core)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.mlkit.text.recognition)

    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.kotlin.test.junit4)
}
