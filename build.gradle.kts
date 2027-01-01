plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
}

/** Runs a script that reads the source and prints each broken rule. */
fun ruleCheck(name: String, about: String, script: String, vararg inputs: String) =
    tasks.register<Exec>(name) {
        group = "verification"
        description = about
        inputs.forEach { this.inputs.files(fileTree(it)) }
        this.inputs.file(script)
        val stamp = layout.buildDirectory.file("checks/$name")
        outputs.file(stamp)
        commandLine("python3", script)
        doLast { stamp.get().asFile.run { parentFile.mkdirs(); writeText("ok") } }
    }

val checkPurity = ruleCheck(
    "checkPurity", "Finds files, clocks, random values and Android calls in the pure code.",
    "scripts/check_purity.py", "rust/orgzly/src", "rust/rules/src",
)
val checkWording = ruleCheck(
    "checkWording", "Finds text outside strings.xml and words that docs/WORDING.md tells us to avoid.",
    "scripts/check_wording.py", "app/src/main", "shared/src", "desktop/src/main",
)

// Builds the server that runs Thoughty, so that the tests of both apps can connect to the real one.
tasks.register<Exec>("serverForTests") {
    val source = fileTree("rust") { include("Cargo.*", "*/Cargo.toml", "orgzly/src/**", "rules/src/**", "server/src/**") }
    val built = layout.projectDirectory.file("rust/target/debug/reorgz-server").asFile
    val program = layout.buildDirectory.file("server/reorgz-server")
    inputs.files(source, "flake.lock").withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(program)
    outputs.cacheIf { true }
    workingDir("rust")
    commandLine("cargo", "build", "--quiet", "--locked", "-p", "server")
    doLast { built.copyTo(program.get().asFile, overwrite = true).setExecutable(true) }
}

subprojects {
    tasks.matching { it.name == "check" }.configureEach { dependsOn(checkPurity, checkWording) }
}
