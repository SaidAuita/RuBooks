package com.rubooks.app.desktop

import com.rubooks.app.BuildConfig
import com.rubooks.app.DesktopPaths
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * На Windows libtorrent4j-windows хранит lib/x86_64/libtorrent4j.dll внутри JAR, но org.libtorrent4j.swig.libtorrent_jni
 * вызывает System.loadLibrary("libtorrent4j") если не задан системный путь "libtorrent4j.jni.path".
 * Извлекаем DLL один раз при старте приложения и передаём её абсолютный путь в libtorrent4j.jni.path.
 */
object DesktopNativeLoader {
    private val initialized = AtomicBoolean(false)

    fun ensureLibtorrentLoaded() {
        if (!initialized.compareAndSet(false, true)) return
        if (!System.getProperty("libtorrent4j.jni.path").isNullOrBlank()) return

        val resourceCandidates = listOf(
            "/lib/x86_64/libtorrent4j.dll",
            "/lib/x86/libtorrent4j.dll",
        )
        val streamAndName = resourceCandidates.firstNotNullOfOrNull { res ->
            DesktopNativeLoader::class.java.getResourceAsStream(res)?.let { it to res }
        } ?: return

        val (input, _) = streamAndName
        val nativeDir = File(DesktopPaths.cacheDir, "natives/libtorrent4j-${BuildConfig.VERSION_NAME}").apply { mkdirs() }
        val dllFile = File(nativeDir, "libtorrent4j.dll")

        input.use { stream ->
            val bytes = stream.readBytes()
            if (!dllFile.exists() || dllFile.length() != bytes.size.toLong()) {
                val tmp = File(nativeDir, "libtorrent4j.${System.nanoTime()}.tmp")
                tmp.writeBytes(bytes)
                runCatching {
                    if (dllFile.exists()) dllFile.delete()
                }
                if (!tmp.renameTo(dllFile)) {
                    if (!dllFile.exists()) {
                        tmp.copyTo(dllFile, overwrite = true)
                    }
                    tmp.delete()
                }
            }
        }

        if (dllFile.exists() && dllFile.length() > 0L) {
            System.setProperty("libtorrent4j.jni.path", dllFile.absolutePath)
        }
    }
}
