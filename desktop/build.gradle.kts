import groovy.json.JsonOutput
import javax.inject.Inject
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.process.ExecOperations
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

/** Writes the Kotlin code that calls Rust, and builds the library. The Nix package brings both, ready to use. */
@CacheableTask
abstract class RustForDesktop : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal abstract val folder: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val source: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val settings: RegularFileProperty
    @get:OutputDirectory abstract val kotlin: DirectoryProperty
    @get:OutputDirectory abstract val library: DirectoryProperty

    private fun run(vararg command: String) { exec.exec { workingDir(folder); commandLine(*command) } }

    @TaskAction fun build() {
        run("cargo", "build", "--release", "--quiet", "--locked", "-p", "phone", "--features", "bindings")
        val built = folder.file("target/release/${System.mapLibraryName("reorgz")}").get().asFile
        run("target/release/bindings", "generate", built.path, "--language", "kotlin", "--no-format", "--config", settings.get().asFile.path, "--out-dir", kotlin.get().asFile.path)
        built.copyTo(library.file(built.name).get().asFile, overwrite = true)
    }
}

/** Turns the app's text into the `R` that the shared screens use. A later file can say something in other words. */
@CacheableTask
abstract class TextsForDesktop : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val texts: ConfigurableFileCollection
    @get:OutputDirectory abstract val kotlin: DirectoryProperty
    @get:OutputDirectory abstract val resources: DirectoryProperty

    /** Reads a value by Android's rules. */
    private fun plain(raw: String): String {
        val line = raw.trim().replace(Regex("\\s+"), " ")
        return Regex("""\\u([0-9a-fA-F]{4})|\\(.)|"""").replace(line) { m ->
            if (m.groupValues[1].isNotEmpty()) m.groupValues[1].toInt(16).toChar().toString() else when (val c = m.groupValues[2]) { "n" -> "\n"; "t" -> "\t"; else -> c }
        }
    }

    @TaskAction fun write() {
        val words = sortedMapOf<String, String>()
        val counts = sortedMapOf<String, Map<String, String>>()
        for (file in texts.files) {
            val all = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
            for (e in (0 until all.length).map(all::item).filterIsInstance<Element>()) when (e.tagName) {
                "string" -> words[e.getAttribute("name")] = plain(e.textContent)
                "plurals" -> counts[e.getAttribute("name")] = e.getElementsByTagName("item").let { items -> (0 until items.length).map { items.item(it) as Element } }.associate { it.getAttribute("quantity") to plain(it.textContent) }
            }
        }
        fun ids(names: Collection<String>) = names.withIndex().joinToString("\n") { (i, n) -> "        const val $n = $i" }
        kotlin.file("R.kt").get().asFile.writeText("package com.collintfr.reorgz\n\nobject R {\n    object string {\n${ids(words.keys)}\n    }\n    object plurals {\n${ids(counts.keys)}\n    }\n}\n")
        resources.file("texts.json").get().asFile.writeText(JsonOutput.toJson(mapOf("words" to words.values, "counts" to counts.values)))
    }
}

val rustForDesktop = tasks.register<RustForDesktop>("rustForDesktop") {
    folder = rootProject.layout.projectDirectory.dir("rust")
    source.from(rootProject.fileTree("rust") { include("Cargo.*", "*/Cargo.toml", "*/uniffi.toml", "orgzly/src/**", "rules/src/**", "phone/src/**") }, rootProject.file("flake.lock"))
    settings = layout.projectDirectory.file("uniffi.toml")
    kotlin = layout.buildDirectory.dir("generated/rust/kotlin")
    library = layout.buildDirectory.dir("rust")
}

val textsForDesktop = tasks.register<TextsForDesktop>("textsForDesktop") {
    texts.from(rootProject.files("app/src/main/res/values/strings.xml", "app/src/main/res/values/strings_service.xml"), file("src/main/res/values/strings.xml"))
    kotlin = layout.buildDirectory.dir("generated/texts/kotlin")
    resources = layout.buildDirectory.dir("generated/texts/resources")
}

// A folder with the Rust library and its Kotlin code, if something else built them.
val rust = providers.environmentVariable("RUST_FOR_DESKTOP")

kotlin { jvmToolchain(21) }

sourceSets.test { kotlin.srcDir(rootProject.file("shared/src/test")) }

sourceSets.main {
    kotlin.srcDir(rootProject.file("shared/src/kotlin"))
    kotlin.srcDir(textsForDesktop.map { it.kotlin })
    if (rust.isPresent) kotlin.srcDir("${rust.get()}/kotlin") else kotlin.srcDir(rustForDesktop.map { it.kotlin })
    resources.srcDir(textsForDesktop.map { it.resources })
}

dependencies {
    implementation(libs.compose.desktop)
    implementation(libs.compose.desktop.material3)
    implementation(libs.compose.desktop.icons)
    implementation(libs.compose.desktop.lifecycle)
    implementation(libs.kotlinx.coroutines.swing)
    // The desktop's own folder window, notifications, and choice of light or dark.
    implementation(libs.filekit)
    implementation(libs.dbus)
    implementation(libs.dbus.socket)
    runtimeOnly(libs.slf4j.nop)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jna)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.okhttp.tls)
    implementation(libs.okhttp.digest)
    implementation(libs.jgit)
    implementation(libs.jgit.ssh) { exclude(group = "org.apache.sshd", module = "sshd-sftp") }

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit4)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.compose.desktop.test)
}

val rustLibrary = if (rust.isPresent) file(rust.get()) else layout.buildDirectory.dir("rust").get().asFile

/** Lets a program find the Rust code and the libraries that draw the window. */
fun JavaForkOptions.forDesktop() {
    systemProperty("jna.library.path", rustLibrary.path)
    environment("LD_LIBRARY_PATH", System.getenv("DESKTOP_LIBRARIES") ?: System.getenv("LD_LIBRARY_PATH") ?: "")
}

// Starts the app from the code.
tasks.register<JavaExec>("run") {
    mainClass = "com.collintfr.reorgz.desktop.MainKt"
    classpath = sourceSets.main.get().runtimeClasspath
    if (!rust.isPresent) dependsOn(rustForDesktop)
    forDesktop()
}

tasks.test {
    if (!rust.isPresent) inputs.files(rustForDesktop.map { it.library })
    inputs.files(rootProject.tasks.named("serverForTests"))
    systemProperty("server", rootProject.layout.buildDirectory.file("server/reorgz-server").get().asFile.path)
    systemProperty("screenshots", System.getProperty("screenshots") ?: "")
    environment("LC_ALL", "C.UTF-8")
    forDesktop()
}

/** Puts the app and its libraries in one folder, for the Nix package. */
abstract class Collect : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val libraries: ConfigurableFileCollection
    @get:OutputDirectory abstract val folder: DirectoryProperty

    // Some libraries have the same file name, and Java must read them in this order. So each name starts with a number.
    @TaskAction fun copy() {
        folder.get().asFile.run { deleteRecursively(); mkdirs() }
        libraries.files.forEachIndexed { i, jar -> jar.copyTo(folder.file("%03d-%s".format(i, jar.name)).get().asFile) }
    }
}

tasks.register<Collect>("collect") {
    libraries.from(tasks.jar, configurations.runtimeClasspath)
    folder = layout.buildDirectory.dir("app")
}
