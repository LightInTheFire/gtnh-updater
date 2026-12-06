plugins {
    kotlin("jvm")
    application
}

repositories {
    mavenCentral()
}

version = rootProject.version

application {
    mainClass = "ru.light.gtnh.updater.gui.DesktopKt"
    applicationDefaultJvmArgs = listOf("-Dgtnh.updater.version=$version")
}

dependencies {
    implementation(project(":core"))
    implementation("com.formdev:flatlaf:3.8")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation(kotlin("test"))
}

val guiVersion = version.toString()
// macOS jpackage requires a positive first component in the bundle version.
val bundleVersion = if (System.getProperty("os.name").startsWith("Mac") && guiVersion.startsWith("0.")) "1" else guiVersion
val imageDirectory = layout.buildDirectory.dir("desktop")
val launcherName = "GTNH-Updater"
val appMainClass = application.mainClass.get()
val installDist = tasks.named<Sync>("installDist")
val desktopLibraries = installDist.map { it.destinationDir.resolve("lib") }
val mainJar = tasks.named<Jar>("jar").flatMap { it.archiveFileName }
val jpackage = javaToolchains.launcherFor {
    languageVersion = JavaLanguageVersion.of(25)
}.map { launcher ->
    val executable = if (System.getProperty("os.name").startsWith("Windows")) "jpackage.exe" else "jpackage"
    launcher.metadata.installationPath.file("bin/$executable")
}

tasks.register<Exec>("packageDesktop") {
    dependsOn(installDist)
    inputs.dir(desktopLibraries)
    inputs.property("appVersion", guiVersion)
    inputs.property("bundleVersion", bundleVersion)
    outputs.dir(imageDirectory)
    doFirst {
        val destination = imageDirectory.get().asFile
        destination.deleteRecursively()
        commandLine(
            jpackage.get().asFile.absolutePath, "--type", "app-image",
            "--name", launcherName, "--dest", destination.absolutePath,
            "--input", desktopLibraries.get().absolutePath, "--main-jar", mainJar.get(),
            "--main-class", appMainClass, "--app-version", bundleVersion,
            "--java-options", "-Dgtnh.updater.version=$guiVersion",
        )
    }
}
