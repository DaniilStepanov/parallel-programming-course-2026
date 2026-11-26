plugins {
    java
    application
}

sourceSets.main {
    java.srcDir("student-java/src")
}

val labTools = sourceSets.create("labTools") {
    java.srcDir("student-java")
    java.include("tools/**/*.java", "lab3mock/**/*.java")
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

tasks.named("check") {
    dependsOn(labTools.classesTaskName)
}

application {
    mainClass = "lab3.Harness"
    applicationDefaultJvmArgs = listOf("-Xmx2g")
}

tasks.named<JavaExec>("run") {
    workingDir = file("student-java")
}

tasks.register<JavaExec>("generateSchedule") {
    group = "application"
    description = "Generates the lab 3 schedule in lab3/data."
    classpath = labTools.runtimeClasspath
    mainClass = "tools.Gen"
    workingDir = file("data")
}

val stage1Reference = file("data/expected-stage1.txt")

tasks.register<JavaExec>("checkStage1") {
    group = "verification"
    description = "Checks stage 1 output: --args='<output-file> [expected-file]'."
    classpath = labTools.runtimeClasspath
    mainClass = "tools.Stage1Check"
    workingDir = rootProject.projectDir
    doFirst {
        if (args.size == 1) {
            args(stage1Reference)
        }
    }
}

tasks.register<JavaExec>("runMock") {
    group = "application"
    description = "Runs the mock airline server for stage 2."
    classpath = labTools.runtimeClasspath
    mainClass = "lab3mock.Mock"
    workingDir = file("student-java")
    maxHeapSize = "3g"
}
