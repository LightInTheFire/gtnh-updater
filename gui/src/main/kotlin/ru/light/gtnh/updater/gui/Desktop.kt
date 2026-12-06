package ru.light.gtnh.updater.gui

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.Component
import java.awt.Insets
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import javax.swing.*
import com.formdev.flatlaf.FlatClientProperties
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess
import kotlinx.coroutines.*
import okio.Path
import okio.Path.Companion.toPath
import ru.light.gtnh.updater.core.Updater
import ru.light.gtnh.updater.core.catalog.searchVersions
import ru.light.gtnh.updater.core.config.ConfigChoice
import ru.light.gtnh.updater.core.config.ConfigReview
import ru.light.gtnh.updater.core.config.MigrationProgress
import ru.light.gtnh.updater.core.model.AppSettings
import ru.light.gtnh.updater.core.model.ChannelCatalog
import ru.light.gtnh.updater.core.model.PackChannel
import ru.light.gtnh.updater.core.model.PackVersion
import ru.light.gtnh.updater.core.model.PrismProfile
import ru.light.gtnh.updater.core.model.UpdateSession
import ru.light.gtnh.updater.core.model.UpdateStage
import ru.light.gtnh.updater.core.platform.withUpdaterLock

internal val SwingDispatcher = object : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = EventQueue.invokeLater(block)
}

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("--version"))) {
        println(System.getProperty("gtnh.updater.version", "development"))
        return
    }
    try {
        withUpdaterLock {
            val closed = CountDownLatch(1)
            EventQueue.invokeAndWait {
                val theme = DesktopTheme.load()
                theme.apply()
                DesktopWindow(Updater(System.getProperty("gtnh.updater.version")), theme, closed::countDown).open()
            }
            closed.await()
        }
    } catch (error: Exception) {
        JOptionPane.showMessageDialog(null, error.cause?.message ?: error.message, "GTNH Updater", JOptionPane.ERROR_MESSAGE)
        exitProcess(1)
    }
}

private data class Progress(val label: String, val completed: Long = 0, val total: Long? = null)

private class DesktopWindow(
    private val updater: Updater,
    private var theme: DesktopTheme,
    private val onClose: () -> Unit,
) {
    private val frame = JFrame("GTNH Updater")
    private val scope = CoroutineScope(SupervisorJob() + SwingDispatcher)
    private val progress = AtomicReference(Progress("Ready"))
    private val status = JLabel("Ready")
    private val bar = JProgressBar(0, 100)
    private val cancelButton = JButton("Cancel")
    private val actions = mutableListOf<JButton>()
    private val channel = JComboBox(PackChannel.entries.toTypedArray())
    private val search = JTextField()
    private val versions = JList<PackVersion>().apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        fixedCellHeight = 38
        style("selectionArc: 10; cellMargins: 0,12,0,12")
    }
    private var catalog = ChannelCatalog(emptyList(), status = "")
    private var operation: Job? = null
    private var closeRequested = false
    private val timer = Timer(100) {
        val current = progress.get()
        status.text = current.label
        val total = current.total
        bar.isVisible = operation != null
        bar.isIndeterminate = total == null
        bar.value = if (total != null && total > 0) ((current.completed.toDouble() / total) * 100).toInt() else 0
    }

    fun open() {
        frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent) {
                val running = operation
                if (running == null) close() else {
                    closeRequested = true
                    running.cancel()
                }
            }
        })
        versions.setCellRenderer { list, item, index, selected, focused ->
            DefaultListCellRenderer().getListCellRendererComponent(list, item?.id, index, selected, focused)
        }
        search.toolTipText = "Fuzzy search by GTNH version"
        search.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Search versions")
        search.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true)
        search.onChange(::showVersions)
        channel.addActionListener { browse() }

        val themeButton = JButton(themeButtonText()).apply {
            addActionListener {
                theme = if (theme == DesktopTheme.DARK) DesktopTheme.LIGHT else DesktopTheme.DARK
                theme.apply()
                theme.save()
                text = themeButtonText()
            }
        }
        val header = JPanel(BorderLayout(12, 0)).apply {
            add(heading("GTNH Updater", large = true), BorderLayout.WEST)
            add(themeButton, BorderLayout.EAST)
            border = BorderFactory.createEmptyBorder(0, 0, 10, 0)
        }
        val tools = JPanel(GridLayout(0, 1, 0, 8)).apply {
            add(heading("Channel"))
            add(channel)
            add(Box.createVerticalStrut(8))
            add(heading("Instances"))
            add(action("Settings") { task("Loading settings…") { editSettings(readSettings()) } })
            add(action("Resume update") { task("Recovering update…") {
                val session = updater.resumeUpdate()
                if (session == null) inform("No pending update.") else continueUpdate(session)
            } })
            add(action("Roll back") { task("Checking rollback…") {
                val session = updater.lastSwitch()?.takeIf { it.stage == UpdateStage.ACTIVATED }
                if (session == null) inform("No update is available for rollback.")
                else if (confirm("Close Minecraft and Prism or MultiMC. Restore the previous instance?")) {
                    updater.rollbackUpdate(session)
                    inform("Previous instance restored.")
                }
            } })
            add(action("Instance copies") { task("Finding copies…") { manageCopies() } })
        }
        val sidebar = JPanel(BorderLayout()).apply {
            add(tools, BorderLayout.NORTH)
            border = BorderFactory.createEmptyBorder(0, 0, 0, 10)
            preferredSize = Dimension(172, 0)
        }
        val browserControls = JPanel(BorderLayout(8, 0)).apply {
            add(search, BorderLayout.CENTER)
            add(action("Refresh catalog") { browse(force = true) }, BorderLayout.EAST)
        }
        val browser = JPanel(BorderLayout(0, 10)).apply {
            add(JPanel(BorderLayout(0, 8)).apply {
                add(heading("Available versions"), BorderLayout.NORTH)
                add(browserControls, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(JScrollPane(versions), BorderLayout.CENTER)
        }
        val footer = JPanel(BorderLayout(8, 8)).apply {
            add(JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
                add(action("Install as new") { startDownload(install = true) })
                add(action("Update instance") { startDownload(install = false) }.apply {
                    style("background: #315dc4; foreground: #ffffff")
                })
            }, BorderLayout.NORTH)
            add(status, BorderLayout.WEST)
            add(bar, BorderLayout.CENTER)
            add(cancelButton, BorderLayout.EAST)
        }
        cancelButton.isEnabled = false
        cancelButton.addActionListener { operation?.cancel() }
        frame.contentPane = JPanel(BorderLayout(8, 8)).apply {
            border = BorderFactory.createEmptyBorder(18, 20, 16, 20)
            add(header, BorderLayout.NORTH)
            add(sidebar, BorderLayout.WEST)
            add(browser, BorderLayout.CENTER)
            add(footer, BorderLayout.SOUTH)
        }
        frame.minimumSize = Dimension(690, 440)
        frame.setSize(840, 560)
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
        timer.start()
        task("Loading catalog…") {
            updater.migrateLegacyCatalogs()
            val settings = runCatching { updater.loadSettings() }
            if (settings.getOrNull() == null) {
                if (settings.isFailure) inform("Could not read settings. Save new settings to replace the damaged file.")
                editSettings(AppSettings())
            }
            loadVersions(PackChannel.STABLE)
        }
    }

    private fun themeButtonText(): String = if (theme == DesktopTheme.DARK) "Light theme" else "Dark theme"

    private fun close() {
        timer.stop()
        scope.cancel()
        frame.dispose()
        onClose()
    }

    private fun action(label: String, run: () -> Unit) = JButton(label).also { button ->
        button.margin = Insets(6, 12, 6, 12)
        button.alignmentX = Component.LEFT_ALIGNMENT
        button.addActionListener { run() }
        actions += button
    }

    private fun task(label: String, run: suspend () -> Unit) {
        if (operation != null) return
        setBusy(true)
        progress.set(Progress(label))
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) { run() }
            } catch (_: CancellationException) {
                progress.set(Progress("Cancelled"))
            } catch (error: Exception) {
                progress.set(Progress("Operation failed"))
                JOptionPane.showMessageDialog(frame, error.message ?: "Unexpected error.", "GTNH Updater", JOptionPane.ERROR_MESSAGE)
            } finally {
                operation = null
                setBusy(false)
                if (closeRequested) close()
            }
        }
    }

    private fun setBusy(value: Boolean) {
        actions.forEach { it.isEnabled = !value }
        channel.isEnabled = !value
        cancelButton.isEnabled = value
    }

    private fun browse(force: Boolean = false) {
        val selected = channel.selectedItem as? PackChannel ?: return
        task("Loading catalog…") { loadVersions(selected, force) }
    }

    private suspend fun loadVersions(selected: PackChannel, force: Boolean = false) {
        val cached = updater.loadCatalog(selected)
        withContext(SwingDispatcher) {
            catalog = cached
            showVersions()
        }
        val updated = try {
            updater.refreshCatalog(selected, readSettings().githubToken)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            check(cached.versions.isNotEmpty()) { "Could not refresh the catalog and no cached versions are available." }
            cached.copy(status = if (force) "Refresh failed. Showing cached versions." else "Showing cached versions.")
        }
        withContext(SwingDispatcher) {
            catalog = updated
            showVersions()
        }
        progress.set(Progress(updated.status))
    }

    private fun showVersions() {
        val previous = versions.selectedValue?.id
        val matches = searchVersions(catalog.versions, search.text)
        versions.setListData(matches.toTypedArray())
        if (matches.isNotEmpty()) versions.selectedIndex = matches.indexOfFirst { it.id == previous }.coerceAtLeast(0)
    }

    private fun startDownload(install: Boolean) {
        val version = versions.selectedValue ?: return
        val archives = catalog.archives[version.id].orEmpty()
        if (archives.isEmpty()) {
            JOptionPane.showMessageDialog(frame, "No Prism or MultiMC archive is listed for this version.")
            return
        }
        task("Downloading client archive…") {
            val archive = choose(frame, "Choose client archive", archives) { it.label } ?: return@task
            val downloaded = updater.downloadArchive(archive) {
                progress.set(Progress("Downloading client archive…", it.received, it.total))
            }
            val path = downloaded.path
            if (install) {
                val directories = updater.installationDirectories().toList()
                val directory = choosePath("Choose launcher instances directory", directories) ?: return@task
                val installed = updater.installClient(path, directory, version.id) {
                    progress.set(Progress("Installing client…", it.extractedEntries.toLong(), it.totalEntries.toLong()))
                }
                inform("Installed ${installed.name}. Reopen Prism or MultiMC to see it.")
            } else {
                val found = updater.instances.discover()
                val pathChoice = choosePath("Choose the instance to update", found.map { it.directory }) { item ->
                    found.firstOrNull { it.directory == item }?.let { "${it.name} — $item" } ?: item.toString()
                } ?: return@task
                check(updater.instances.instance(pathChoice) != null) { "Select a Prism or MultiMC instance directory." }
                val prepared = updater.prepareInstance(pathChoice, path, version.id) {
                    progress.set(Progress("Preparing candidate…", it.extractedEntries.toLong(), it.totalEntries.toLong()))
                }
                continueUpdate(updater.beginUpdate(prepared))
            }
        }
    }

    private suspend fun continueUpdate(initial: UpdateSession) {
        var session = initial
        val prism = updater.prismProfileFor(initial.prepared.source)
        if (!updater.hasMigrated(session)) {
            if (session.stage == UpdateStage.PREPARED || session.stage == UpdateStage.REGISTERED) {
                val keepNew = "Keep new configs"
                val test = "Test in Prism"
                val options = if (prism == null) listOf(keepNew) else listOf(test, keepNew)
                when (choose(frame, "Keep new configs skips the Minecraft test launch", options) { it }) {
                    keepNew -> session = updater.selectNewConfigs(session)
                    test -> session = updater.launchPrismTest(updater.registerPrismTest(session, checkNotNull(prism)), prism)
                    else -> return
                }
            }
            while (session.stage == UpdateStage.TEST_STARTED) {
                val confirmed = "Minecraft reached the main menu and is closed"
                val retry = "Launch the candidate again"
                val options = if (prism == null) listOf(confirmed) else listOf(confirmed, retry)
                when (choose(frame, "Confirm the clean test", options) { it }) {
                    confirmed -> session = updater.confirmTestClosed(session)
                    retry -> session = updater.launchPrismTest(session, checkNotNull(prism))
                    else -> return
                }
            }
            migrate(session)
        }
        if (!updater.hasMigrated(session)) return
        finishUpdate(session, prism)
    }

    private suspend fun migrate(session: UpdateSession) {
        val tested = session.tested
        val review: ConfigReview
        val choices: Map<String, ConfigChoice>
        if (tested == null) {
            review = updater.reviewPlayerData(session)
            choices = emptyMap()
        } else {
            if (updater.extraModsPending(tested)) {
                val extras = updater.reviewExtraMods(tested)
                val selected = selectItems(
                    frame, "Extra mods may be incompatible", extras.paths,
                    if (extras.hasBaseline) extras.paths.toSet() else emptySet(),
                ) ?: return
                updater.transferExtraMods(tested, extras, selected)
            }
            progress.set(Progress("Finding config files…"))
            review = updater.reviewConfigs(tested) {
                progress.set(Progress("Comparing configs… ${it.currentFile.orEmpty()}", it.checkedFiles.toLong(), it.totalFiles.toLong()))
            }
            choices = reviewConfigChanges(frame, review) ?: return
        }
        val selection = selectMigration(frame, review, copySettings = tested != null) ?: return
        progress.set(Progress("Migrating…"))
        val report: (MigrationProgress) -> Unit = {
            progress.set(Progress(
                "Migrating ${it.currentEntry.orEmpty()} — ${it.copiedFiles} files copied",
                it.completedEntries.toLong(), it.totalEntries.toLong(),
            ))
        }
        if (tested == null) updater.migratePlayerData(session, review, selection.ignored, selection.copySettings, report)
        else updater.migrateInstance(tested, review, choices, selection.ignored, selection.copySettings, report)
    }

    private suspend fun finishUpdate(initial: UpdateSession, prism: PrismProfile?) {
        var session = initial
        val activate = "Activate update"
        val test = "Test migrated instance"
        val options = if (prism == null) listOf(activate) else listOf(activate, test)
        while (true) {
            when (choose(frame, "Migration complete", options) { it }) {
                test -> {
                    session = updater.launchPrismTest(session, checkNotNull(prism))
                    inform("Check the Minecraft menu, then close the game before activation.")
                }
                activate -> {
                    if (confirm("Close Minecraft and Prism or MultiMC. Activate the candidate and keep the original as a backup?")) {
                        updater.activateUpdate(session)
                        inform("Update activated. Reopen Prism or MultiMC.")
                    }
                    return
                }
                else -> return
            }
        }
    }

    private fun readSettings(): AppSettings = runCatching { updater.loadSettings() }.getOrNull() ?: AppSettings()

    private suspend fun editSettings(settings: AppSettings) {
        val updated = withContext(SwingDispatcher) {
            val token = JPasswordField(settings.githubToken.orEmpty())
            val servers = JCheckBox("Remove DefaultServerList", settings.removeDefaultServerList)
            val mods = JCheckBox("Offer to transfer extra mods", settings.transferExtraMods)
            val panel = JPanel(GridLayout(0, 1, 0, 6)).apply {
                add(JLabel("GitHub token (optional)").apply { labelFor = token })
                add(token)
                add(servers)
                add(mods)
            }
            if (JOptionPane.showConfirmDialog(frame, panel, "Settings", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                AppSettings(token.password.concatToString().ifBlank { null }, servers.isSelected, mods.isSelected)
            } else null
        }
        if (updated != null) updater.saveSettings(updated)
        progress.set(Progress("Ready"))
    }

    private suspend fun manageCopies() {
        val copies = updater.listInstanceCopies()
        val selected = choose(frame, "Instance copies", copies) {
            "${it.kind}: ${it.path.name}${it.protection?.let { reason -> " — $reason" }.orEmpty()}"
        } ?: return
        if (selected.protection != null) inform(checkNotNull(selected.protection))
        else if (confirm("Permanently delete this copy?\n${selected.path}")) updater.deleteInstanceCopy(selected.path)
    }

    private suspend fun choosePath(title: String, paths: List<Path>, label: (Path) -> String = Path::toString): Path? =
        withContext(SwingDispatcher) {
            chooseOnSwing(frame, title, paths.map { PathItem(it, label(it)) } + PathItem(null, "Browse folders…")) { it.label }
                ?.let { item ->
                    item.path ?: JFileChooser().apply {
                        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    }.let { chooser ->
                        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.absolutePath.toPath()
                        else null
                    }
                }
        }

    private suspend fun confirm(message: String): Boolean = withContext(SwingDispatcher) {
        JOptionPane.showConfirmDialog(frame, message, "GTNH Updater", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION
    }

    private suspend fun inform(message: String) = withContext(SwingDispatcher) {
        progress.set(Progress(message))
        JOptionPane.showMessageDialog(frame, message)
    }
}

private data class PathItem(val path: Path?, val label: String)
