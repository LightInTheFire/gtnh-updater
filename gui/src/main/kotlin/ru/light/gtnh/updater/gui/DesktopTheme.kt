package ru.light.gtnh.updater.gui

import com.formdev.flatlaf.FlatClientProperties
import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLaf
import com.formdev.flatlaf.FlatLightLaf
import java.util.prefs.Preferences
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.UIManager

internal enum class DesktopTheme {
    DARK,
    LIGHT;

    fun apply() {
        UIManager.setLookAndFeel(if (this == DARK) FlatDarkLaf() else FlatLightLaf())
        UIManager.put("Component.arc", 12)
        UIManager.put("Button.arc", 12)
        UIManager.put("TextComponent.arc", 12)
        UIManager.put("ScrollBar.thumbArc", 12)
        UIManager.put("ProgressBar.arc", 12)
        FlatLaf.updateUI()
    }

    fun save() {
        runCatching { preferences().put(THEME_KEY, name) }
    }

    companion object {
        private const val THEME_KEY = "desktopTheme"

        fun load(): DesktopTheme = runCatching {
            val stored = preferences().get(THEME_KEY, DARK.name)
            entries.firstOrNull { it.name == stored } ?: DARK
        }.getOrDefault(DARK)

        private fun preferences(): Preferences = Preferences.userNodeForPackage(DesktopTheme::class.java)
    }
}

internal fun JComponent.style(value: String) {
    putClientProperty(FlatClientProperties.STYLE, value)
}

internal fun heading(text: String, large: Boolean = false) = JLabel(text).apply {
    style(if (large) "font: bold +9" else "font: bold +2")
}
