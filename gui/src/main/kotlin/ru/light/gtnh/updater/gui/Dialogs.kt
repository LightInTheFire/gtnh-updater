package ru.light.gtnh.updater.gui

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import kotlinx.coroutines.withContext
import ru.light.gtnh.updater.core.catalog.fuzzySearch
import ru.light.gtnh.updater.core.config.ConfigChange
import ru.light.gtnh.updater.core.config.ConfigChoice
import ru.light.gtnh.updater.core.config.ConfigReview

internal fun JTextField.onChange(action: () -> Unit) {
    document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(event: DocumentEvent) = action()
        override fun removeUpdate(event: DocumentEvent) = action()
        override fun changedUpdate(event: DocumentEvent) = action()
    })
}

internal suspend fun <T> choose(frame: JFrame, title: String, items: List<T>, label: (T) -> String): T? =
    withContext(SwingDispatcher) { chooseOnSwing(frame, title, items, label) }

internal fun <T> chooseOnSwing(frame: JFrame, title: String, items: List<T>, label: (T) -> String): T? {
    if (items.isEmpty()) {
        JOptionPane.showMessageDialog(frame, "No entries are available.", title, JOptionPane.INFORMATION_MESSAGE)
        return null
    }
    val search = JTextField()
    val list = JList<String>()
    var matches = items
    fun update() {
        matches = fuzzySearch(items, search.text) { listOf(label(it)) }
        list.setListData(matches.map(label).toTypedArray())
        if (matches.isNotEmpty()) list.selectedIndex = 0
    }
    search.onChange(::update)
    update()
    val panel = JPanel(BorderLayout(8, 8)).apply {
        add(JPanel(BorderLayout(6, 0)).apply {
            add(JLabel("Search").apply { labelFor = search }, BorderLayout.WEST)
            add(search, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        add(JScrollPane(list), BorderLayout.CENTER)
        preferredSize = Dimension(540, 270)
    }
    if (JOptionPane.showConfirmDialog(frame, panel, title, JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return null
    return matches.getOrNull(list.selectedIndex)
}

internal suspend fun selectItems(frame: JFrame, title: String, entries: List<String>, initial: Set<String>): Set<String>? =
    withContext(SwingDispatcher) {
        val choices = checkboxList(entries, initial)
        val result = JOptionPane.showConfirmDialog(frame, choices.panel, title, JOptionPane.OK_CANCEL_OPTION)
        if (result == JOptionPane.OK_OPTION) choices.selected() else null
    }

internal data class MigrationSelection(val ignored: Set<String>, val copySettings: Boolean)

internal suspend fun selectMigration(
    frame: JFrame,
    review: ConfigReview,
    copySettings: Boolean,
): MigrationSelection? = withContext(SwingDispatcher) {
    val choices = checkboxList(review.playerFolders, review.ignoredPlayerFolders)
    val settings = JCheckBox("Copy old Minecraft settings", copySettings)
    val content = JPanel(BorderLayout(8, 8)).apply {
        add(JLabel("Check folders to skip. Close Minecraft before migrating."), BorderLayout.NORTH)
        add(choices.panel, BorderLayout.CENTER)
        add(settings, BorderLayout.SOUTH)
    }
    val result = JOptionPane.showConfirmDialog(frame, content, "Migrate player data", JOptionPane.OK_CANCEL_OPTION)
    if (result == JOptionPane.OK_OPTION) MigrationSelection(choices.selected(), settings.isSelected) else null
}

private class CheckboxList(val panel: JPanel, val checks: Map<String, JCheckBox>) {
    fun selected(): Set<String> = checks.filterValues { it.isSelected }.keys
}

private fun checkboxList(entries: List<String>, initial: Set<String>): CheckboxList {
    val search = JTextField()
    val checks = entries.associateWith { JCheckBox(it, it in initial) }
    val rows = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS) }
    fun update() {
        rows.removeAll()
        for (match in fuzzySearch(entries, search.text) { listOf(it) }) rows.add(checks.getValue(match))
        if (entries.isEmpty()) rows.add(JLabel("No entries to select."))
        rows.revalidate()
        rows.repaint()
    }
    search.onChange(::update)
    update()
    val panel = JPanel(BorderLayout(8, 8)).apply {
        add(JPanel(BorderLayout(6, 0)).apply {
            add(JLabel("Search").apply { labelFor = search }, BorderLayout.WEST)
            add(search, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        add(JScrollPane(rows), BorderLayout.CENTER)
        preferredSize = Dimension(560, 280)
    }
    return CheckboxList(panel, checks)
}

internal class ConfigSelections(remembered: Map<String, ConfigChoice>) {
    private val values = remembered.toMutableMap()

    operator fun get(id: String): ConfigChoice = values[id] ?: ConfigChoice.NEW
    fun select(id: String, choice: ConfigChoice) {
        values[id] = choice
    }
    fun selectAllNew(ids: Iterable<String>) = ids.forEach { select(it, ConfigChoice.NEW) }
    fun snapshot(): Map<String, ConfigChoice> = values.toMap()
}

internal suspend fun reviewConfigChanges(frame: JFrame, review: ConfigReview): Map<String, ConfigChoice>? =
    withContext(SwingDispatcher) {
        val changes = review.changes
        if (changes.isEmpty()) return@withContext emptyMap()
        val selections = ConfigSelections(changes.mapNotNull { change -> change.remembered?.let { change.id to it } }.toMap())
        val search = JTextField()
        val list = JList<String>()
        val old = diffText()
        val new = diffText()
        val useOld = JButton("Keep old")
        val useNew = JButton("Use new")
        val allNew = JButton("Use all new")
        var matches = changes
        fun label(change: ConfigChange): String {
            val location = change.jsonPointer ?: "Line ${change.newLine}"
            return "${change.path} · $location · ${selections[change.id].name}"
        }
        fun showPreview() {
            val selected = matches.getOrNull(list.selectedIndex)
            old.text = selected?.oldLines?.joinToString("\n").orEmpty()
            new.text = selected?.newLines?.joinToString("\n").orEmpty()
            old.caretPosition = 0
            new.caretPosition = 0
            useOld.isEnabled = selected != null
            useNew.isEnabled = selected != null
        }
        fun update() {
            val previous = matches.getOrNull(list.selectedIndex)?.id
            matches = fuzzySearch(changes, search.text) { listOf(it.path, it.jsonPointer.orEmpty()) }
            list.setListData(matches.map(::label).toTypedArray())
            if (matches.isNotEmpty()) list.selectedIndex = matches.indexOfFirst { it.id == previous }.coerceAtLeast(0)
            showPreview()
        }
        list.addListSelectionListener { showPreview() }
        search.onChange(::update)
        useOld.addActionListener {
            matches.getOrNull(list.selectedIndex)?.let { selections.select(it.id, ConfigChoice.OLD) }
            update()
        }
        useNew.addActionListener {
            matches.getOrNull(list.selectedIndex)?.let { selections.select(it.id, ConfigChoice.NEW) }
            update()
        }
        allNew.addActionListener {
            selections.selectAllNew(changes.map { it.id })
            update()
        }
        update()
        val preview = JPanel(GridLayout(1, 2, 8, 0)).apply {
            add(diffColumn("Old", old))
            add(diffColumn("New", new))
        }
        val panel = JPanel(BorderLayout(8, 8)).apply {
            add(JPanel(BorderLayout(6, 0)).apply {
                add(JLabel("Search configs").apply { labelFor = search }, BorderLayout.WEST)
                add(search, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JScrollPane(list), preview).apply { resizeWeight = 0.35 }, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
                add(useOld)
                add(useNew)
                add(allNew)
            }, BorderLayout.SOUTH)
            preferredSize = Dimension(850, 420)
        }
        if (JOptionPane.showConfirmDialog(frame, panel, "Review configs", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            selections.snapshot()
        } else null
    }

private fun diffText() = JTextArea().apply {
    isEditable = false
    lineWrap = true
    font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
}

private fun diffColumn(title: String, text: JTextArea) = JPanel(BorderLayout()).apply {
    add(JLabel(title), BorderLayout.NORTH)
    add(JScrollPane(text), BorderLayout.CENTER)
}
