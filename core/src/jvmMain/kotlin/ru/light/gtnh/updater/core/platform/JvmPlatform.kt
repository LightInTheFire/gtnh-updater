package ru.light.gtnh.updater.core.platform

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import okio.Path
import ru.light.gtnh.updater.core.model.PrismProfile

internal actual fun readEnvironmentVariable(name: String): String? = System.getenv(name)

internal actual fun protectSettingsFile(path: Path) {
    val file = Paths.get(path.toString())
    Files.getFileAttributeView(file, PosixFileAttributeView::class.java)
        ?.setPermissions(PosixFilePermissions.fromString("rw-------"))
}

internal actual fun <T> withFileLock(path: Path, action: () -> T): T {
    val channel = try {
        FileChannel.open(Paths.get(path.toString()), CREATE, WRITE)
    } catch (error: IOException) {
        throw IOException("Could not open the updater lock. Check whether another updater is running.", error)
    }
    return channel.use {
        val lock = try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }
        checkNotNull(lock) { "Another GTNH Updater process is already running." }.use { action() }
    }
}

internal actual fun startPrismProcess(profile: PrismProfile, arguments: List<String>) {
    val os = System.getProperty("os.name")
    val commands = when {
        profile.flatpak -> listOf(listOf("flatpak", "run", "org.prismlauncher.PrismLauncher"))
        os.startsWith("Windows") -> buildList {
            add(listOf((profile.root / "prismlauncher.exe").toString()))
            for (variable in listOf("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
                System.getenv(variable)?.let { directory ->
                    add(listOf(Paths.get(directory, "PrismLauncher", "prismlauncher.exe").toString()))
                    add(listOf(Paths.get(directory, "Programs", "PrismLauncher", "prismlauncher.exe").toString()))
                }
            }
            add(listOf("prismlauncher.exe"))
        }
        os.startsWith("Mac") -> {
            val bundleExecutable = "Applications/Prism Launcher.app/Contents/MacOS/prismlauncher"
            listOfNotNull(
                listOf("prismlauncher"),
                listOf("/$bundleExecutable"),
                System.getenv("HOME")?.let { listOf("$it/$bundleExecutable") },
            )
        }
        else -> listOf(listOf((profile.root / "bin/prismlauncher").toString()), listOf("prismlauncher"))
    }
    for (command in commands) {
        try {
            ProcessBuilder(command + arguments).inheritIO().start()
            return
        } catch (_: IOException) {
            continue
        }
    }
    error("Could not start Prism Launcher.")
}
