package ru.light.gtnh.updater.presentation.tui

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.windows.ENABLE_PROCESSED_OUTPUT
import platform.windows.ENABLE_VIRTUAL_TERMINAL_PROCESSING
import platform.windows.GetConsoleMode
import platform.windows.GetStdHandle
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.SetConsoleMode

@OptIn(ExperimentalForeignApi::class)
internal actual fun enableTerminalOutput(): AutoCloseable? = memScoped {
    val output = GetStdHandle(STD_OUTPUT_HANDLE)
    val mode = alloc<UIntVar>()
    if (GetConsoleMode(output, mode.ptr) == 0) return@memScoped null
    val original = mode.value
    val required = ENABLE_PROCESSED_OUTPUT.toUInt() or ENABLE_VIRTUAL_TERMINAL_PROCESSING.toUInt()
    if (SetConsoleMode(output, original or required) == 0) return@memScoped null
    AutoCloseable { SetConsoleMode(output, original) }
}
