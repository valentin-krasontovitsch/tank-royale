plugins {
    application
    alias(libs.plugins.kotlin.jvm)
}

description = "Robocode Tank Royale Tournament Runner"

application {
    mainClass.set("TournamentKt")
}

dependencies {
    implementation(project(":runner"))
}

tasks.named<JavaExec>("run") {
    // Ensure the embedded server/booter JARs are bundled into the runner's class dir
    // before the JVM starts, so BattleRunner can locate them as classpath resources.
    dependsOn(":runner:copyJars")

    workingDir = rootProject.projectDir

    // Forward all environment variables so BOTS_DIR, TPS, etc. reach the process.
    environment(System.getenv())

    // Wire terminal stdin through so readLine() works for the "press Enter" prompt.
    standardInput = System.`in`
}
