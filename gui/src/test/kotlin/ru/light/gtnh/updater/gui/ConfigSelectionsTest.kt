package ru.light.gtnh.updater.gui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

import ru.light.gtnh.updater.core.config.ConfigChoice

class ConfigSelectionsTest {
    @Test
    fun preservesRememberedChoicesAndAppliesAllNewToHiddenChanges() {
        val selections = ConfigSelections(mapOf("hidden" to ConfigChoice.OLD))
        assertEquals(ConfigChoice.OLD, selections["hidden"])
        assertEquals(ConfigChoice.NEW, selections["unseen"])
        assertFalse("unseen" in selections.snapshot())
        selections.select("visible", ConfigChoice.OLD)
        selections.selectAllNew(listOf("visible", "hidden"))
        assertEquals(mapOf("visible" to ConfigChoice.NEW, "hidden" to ConfigChoice.NEW), selections.snapshot())
    }
}
