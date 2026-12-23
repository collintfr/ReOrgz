// Plants small bugs in the code and checks that a test catches each one.
// Use -Pmutate=Alarms to check one file only.
val pitest: Configuration = configurations.create("pitest")
dependencies {
    pitest("org.pitest:pitest-command-line:1.31.1")
    pitest("org.pitest:pitest-junit5-plugin:1.2.3")
    pitest("org.junit.platform:junit-platform-launcher:1.13.4")
}
val sourceSets = extensions.getByType<SourceSetContainer>()
val targetPackage = if (project.name == "liborgzly") "com.collintfr.orgzly" else "com.collintfr.reorgz.core"
tasks.register<JavaExec>("mutationTest") {
    group = "verification"
    description = "Finds tests that catch nothing, and code that no test checks."
    dependsOn("testClasses")
    mainClass.set("org.pitest.mutationtest.commandline.MutationCoverageReport")
    val main = sourceSets["main"]
    val test = sourceSets["test"]
    classpath = pitest + test.runtimeClasspath
    val report = layout.buildDirectory.dir("reports/mutation").get().asFile
    args(
        "--reportDir", report.path,
        "--targetClasses", (findProperty("mutate") as String?)?.let { name -> "$targetPackage.*$name*" } ?: "$targetPackage.*",
        // Emacs starts too slowly to run for each planted bug.
        "--excludedTestClasses", "$targetPackage.Emacs*",
        // A few random cases catch most bugs. The normal tests use many more.
        "--jvmArgs", "-Dproperty.cases=25",
        "--targetTests", "$targetPackage.*Test",
        "--sourceDirs", main.allSource.srcDirs.joinToString(",") { it.path },
        // Plant bugs only in the real code, not in the tests.
        "--mutableCodePaths", main.output.classesDirs.files.joinToString(",") { it.path },
        "--threads", "3",
        "--outputFormats", "XML,HTML",
        "--timestampedReports=false",
        "--timeoutConst", "2000",
    )
}
