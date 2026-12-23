// Plants small bugs in the code and checks that a test catches each one.
val pitest: Configuration by configurations.creating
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
        "--targetClasses", "$targetPackage.*",
        "--targetTests", "$targetPackage.*Test",
        "--sourceDirs", main.allSource.srcDirs.joinToString(",") { it.path },
        "--threads", "4",
        "--outputFormats", "XML,HTML",
        "--timestampedReports=false",
        "--fullMutationMatrix=true",
        "--timeoutConst", "8000",
    )
}
