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
    "checkPurity", "Finds files, clocks, random values and Android calls in the pure modules.",
    "scripts/check_purity.py", "liborgzly/src/main", "core/src/main", "rust/orgzly/src", "rust/rules/src",
)
val checkWording = ruleCheck(
    "checkWording", "Finds text outside strings.xml and words that docs/WORDING.md tells us to avoid.",
    "scripts/check_wording.py", "app/src/main",
)

subprojects {
    tasks.matching { it.name == "check" }.configureEach { dependsOn(checkPurity, checkWording) }
}
