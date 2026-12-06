package ru.light.gtnh.updater.gui

import java.awt.EventQueue
import javax.swing.UIManager
import kotlin.test.Test
import kotlin.test.assertTrue

class DesktopThemeTest {
    @Test
    fun providesDistinctDarkAndLightPalettes() {
        EventQueue.invokeAndWait {
            val original = UIManager.getLookAndFeel()
            try {
                DesktopTheme.DARK.apply()
                val dark = UIManager.getColor("Panel.background")
                DesktopTheme.LIGHT.apply()
                val light = UIManager.getColor("Panel.background")
                assertTrue(dark.red < 96)
                assertTrue(light.red > 192)
            } finally {
                UIManager.setLookAndFeel(original)
            }
        }
    }
}
