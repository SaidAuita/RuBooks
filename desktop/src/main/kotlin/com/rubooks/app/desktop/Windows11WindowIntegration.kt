package com.rubooks.app.desktop

import com.rubooks.app.DesktopPaths
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Window
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

private interface Dwmapi : StdCallLibrary {
    fun DwmSetWindowAttribute(
        hwnd: WinDef.HWND,
        dwAttribute: Int,
        pvAttribute: Pointer,
        cbAttribute: Int,
    ): Int

    companion object {
        const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
        const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
        const val DWMWCP_ROUND = 2
        val INSTANCE: Dwmapi? = runCatching {
            Native.load("dwmapi", Dwmapi::class.java)
        }.getOrNull()
    }
}

object Windows11WindowIntegration {
    private var lookAndFeelConfigured = false

    fun configureSystemLookAndFeel() {
        if (lookAndFeelConfigured) return
        lookAndFeelConfigured = true
        runCatching {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
        }
    }

    /**
     * Включает нативный тёмный заголовок окна и скруглённые углы Windows 11 (DWM).
     */
    fun applyWindows11DarkTitleBar(window: Window) {
        val applyNow = {
            runCatching {
                if (window.isDisplayable) {
                    val dwm = Dwmapi.INSTANCE ?: return@runCatching
                    val hwndPtr = Native.getComponentPointer(window) ?: return@runCatching
                    val hwnd = WinDef.HWND(hwndPtr)
                    val darkVal = IntByReference(1)
                    dwm.DwmSetWindowAttribute(hwnd, Dwmapi.DWMWA_USE_IMMERSIVE_DARK_MODE, darkVal.pointer, 4)
                    val roundVal = IntByReference(Dwmapi.DWMWCP_ROUND)
                    dwm.DwmSetWindowAttribute(hwnd, Dwmapi.DWMWA_WINDOW_CORNER_PREFERENCE, roundVal.pointer, 4)
                }
            }
        }
        if (window.isDisplayable) {
            applyNow()
        }
        javax.swing.SwingUtilities.invokeLater { applyNow() }
        window.addWindowListener(
            object : java.awt.event.WindowAdapter() {
                override fun windowOpened(e: java.awt.event.WindowEvent?) {
                    applyNow()
                }
            },
        )
    }

    fun pickOpenFile(
        parent: Frame?,
        title: String,
        extensions: Set<String> = emptySet(),
        initialDir: File = DesktopPaths.publicDownloadsDir,
    ): File? {
        configureSystemLookAndFeel()
        val dlg = FileDialog(parent, title, FileDialog.LOAD)
        if (initialDir.exists()) {
            dlg.directory = initialDir.absolutePath
        }
        if (extensions.isNotEmpty()) {
            dlg.setFilenameFilter { _, name ->
                val ext = name.substringAfterLast('.', "").lowercase()
                ext in extensions || extensions.any { name.lowercase().endsWith(".$it") }
            }
        }
        dlg.isVisible = true
        val dir = dlg.directory ?: return null
        val file = dlg.file ?: return null
        return File(dir, file).takeIf { it.exists() && it.isFile }
    }

    fun pickSaveFile(
        parent: Frame?,
        title: String,
        defaultFileName: String,
        initialDir: File = DesktopPaths.publicDownloadsDir,
    ): File? {
        configureSystemLookAndFeel()
        val dlg = FileDialog(parent, title, FileDialog.SAVE)
        if (initialDir.exists()) {
            dlg.directory = initialDir.absolutePath
        }
        dlg.file = defaultFileName
        dlg.isVisible = true
        val dir = dlg.directory ?: return null
        val file = dlg.file ?: return null
        return File(dir, file)
    }

    fun pickDirectory(
        parent: Window?,
        title: String,
        initialDir: File? = null,
    ): File? {
        configureSystemLookAndFeel()
        // Используем системный Windows диалог выбора папки через PowerShell / Shell или JFileChooser с системным L&F
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
            val start = initialDir?.takeIf { it.exists() } ?: DesktopPaths.publicDownloadsDir
            currentDirectory = if (start.isDirectory) start else start.parentFile
        }
        val res = chooser.showOpenDialog(parent)
        return if (res == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }
}
