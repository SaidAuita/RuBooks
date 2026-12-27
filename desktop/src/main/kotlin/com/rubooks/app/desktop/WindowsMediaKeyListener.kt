package com.rubooks.app.desktop

import com.rubooks.app.data.diagnostics.AppDebugLog
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Глобальный перехватчик медиа-клавиш Windows 11 (Bluetooth-наушники AVRCP / мультимедиа-клавиатуры):
 * `VK_MEDIA_PLAY_PAUSE`, `VK_MEDIA_STOP`, `VK_MEDIA_NEXT_TRACK`, `VK_MEDIA_PREV_TRACK`.
 *
 * Работает даже когда окно RuBooks находится в фоне или свёрнуто в системный трей.
 * Перехватывает нажатия только если в RuBooks открыта активная аудиокнига ([hasActiveBook]).
 */
class WindowsMediaKeyListener(
    private val hasActiveBook: () -> Boolean,
    private val onPlayPause: () -> Unit,
    private val onStop: () -> Unit,
    private val onNextTrack: () -> Unit,
    private val onPrevTrack: () -> Unit,
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var hookHandle: WinUser.HHOOK? = null
    @Volatile
    private var hookThreadId: Int = 0
    @Volatile
    private var lastEventTimeMs: Long = 0L
    @Volatile
    private var lastEventVk: Int = 0
    private var workerThread: Thread? = null

    // Удерживаем сильную ссылку на callback, чтобы GC не собрал его пока активен Win32 hook
    private var keyboardProc: WinUser.LowLevelKeyboardProc? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val thread = Thread(
            {
                runHookLoop()
            },
            "RuBooks-WinMediaKeys",
        ).apply { isDaemon = true }
        workerThread = thread
        thread.start()
    }

    private fun runHookLoop() {
        val user32 = User32.INSTANCE
        val kernel32 = Kernel32.INSTANCE
        hookThreadId = kernel32.GetCurrentThreadId()

        val proc = WinUser.LowLevelKeyboardProc { nCode, wParam, info ->
            if (nCode >= 0 && info != null) {
                val msg = wParam.toInt()
                val isKeyDown = (msg == WinUser.WM_KEYDOWN || msg == WinUser.WM_SYSKEYDOWN)
                if (isKeyDown) {
                    val vk = info.vkCode
                    if (vk == VK_MEDIA_PLAY_PAUSE || vk == VK_MEDIA_STOP || vk == VK_MEDIA_NEXT_TRACK || vk == VK_MEDIA_PREV_TRACK) {
                        if (hasActiveBook()) {
                            val now = System.currentTimeMillis()
                            // Защита от дребезга Bluetooth-гарнитур (повторный пакет в пределах 180 мс)
                            if (!(vk == lastEventVk && now - lastEventTimeMs < 180L)) {
                                lastEventVk = vk
                                lastEventTimeMs = now
                                dispatchAsync(vk)
                            }
                            return@LowLevelKeyboardProc WinDef.LRESULT(1)
                        }
                    }
                }
            }
            val ptr = info?.pointer?.let { Pointer.nativeValue(it) } ?: 0L
            user32.CallNextHookEx(hookHandle, nCode, wParam, WinDef.LPARAM(ptr))
        }
        keyboardProc = proc

        val hMod = kernel32.GetModuleHandle(null)
        val hhk = user32.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, proc, hMod, 0)
        if (hhk == null) {
            AppDebugLog.w("WinMediaKeys", "SetWindowsHookEx(WH_KEYBOARD_LL) returned null")
            running.set(false)
            return
        }
        hookHandle = hhk
        AppDebugLog.i("WinMediaKeys", "Windows 11 media key hook active (Play/Pause/Stop/Next/Prev)")

        val msg = WinUser.MSG()
        while (running.get()) {
            val res = user32.GetMessage(msg, null, 0, 0)
            if (res <= 0) break
            user32.TranslateMessage(msg)
            user32.DispatchMessage(msg)
        }

        runCatching { user32.UnhookWindowsHookEx(hhk) }
        hookHandle = null
        keyboardProc = null
    }

    private fun dispatchAsync(vk: Int) {
        // Не блокируем поток Win32 LowLevelKeyboardProc — выполняем действие асинхронно
        javax.swing.SwingUtilities.invokeLater {
            runCatching {
                when (vk) {
                    VK_MEDIA_PLAY_PAUSE -> onPlayPause()
                    VK_MEDIA_STOP -> onStop()
                    VK_MEDIA_NEXT_TRACK -> onNextTrack()
                    VK_MEDIA_PREV_TRACK -> onPrevTrack()
                }
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        val tid = hookThreadId
        if (tid != 0) {
            runCatching {
                User32.INSTANCE.PostThreadMessage(tid, WinUser.WM_QUIT, WinDef.WPARAM(0), WinDef.LPARAM(0))
            }
        }
        hookHandle?.let { hhk ->
            runCatching { User32.INSTANCE.UnhookWindowsHookEx(hhk) }
            hookHandle = null
        }
        workerThread = null
    }

    companion object {
        private const val VK_MEDIA_NEXT_TRACK = 0xB0
        private const val VK_MEDIA_PREV_TRACK = 0xB1
        private const val VK_MEDIA_STOP = 0xB2
        private const val VK_MEDIA_PLAY_PAUSE = 0xB3
    }
}
