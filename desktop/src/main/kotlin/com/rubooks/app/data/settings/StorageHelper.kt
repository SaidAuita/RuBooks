package com.rubooks.app.data.settings

import android.content.Context
import android.net.Uri
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.AudioFileFormats
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

data class MediaStoreRootSpec(
    val collectionUri: Uri,
    val baseRelativePath: String,
)

/**
 * Windows 11 реализация файлового доступа без ограничений Android Scoped Storage / MediaStore.
 */
object StorageAccessHelper {
    private const val TAG = "RuBooksStorage"

    fun isDirectoryActuallyWritable(dir: File): Boolean {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return@runCatching false
            if (!dir.isDirectory) return@runCatching false
            val probe = File(dir, ".rubooks_write_probe_${System.nanoTime()}.tmp")
            FileOutputStream(probe).use { out ->
                out.write(0x52)
                out.flush()
            }
            if (!probe.delete() && probe.exists()) {
                probe.deleteOnExit()
            }
            true
        }.getOrElse { err ->
            AppDebugLog.w(TAG, "Direct write probe failed for ${dir.absolutePath}: ${err.message}")
            false
        }
    }

    fun hasAllFilesAccess(context: Context): Boolean = true

    fun resolveMediaStoreSpec(dir: File): MediaStoreRootSpec? = null

    fun canWriteViaMediaStore(dir: File): Boolean = false

    fun writeFileViaMediaStore(
        context: Context,
        rootSpec: MediaStoreRootSpec,
        relSubDir: String,
        fileName: String,
        writer: (OutputStream) -> Unit,
    ): Uri {
        val target = File(File(rootSpec.baseRelativePath, relSubDir), fileName)
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { out ->
            writer(out)
            out.flush()
        }
        return Uri.fromFile(target)
    }

    fun cleanupCancelledCopy(
        context: Context?,
        destDir: File,
        stopAtRoot: File? = null,
        mediaUris: List<Uri> = emptyList(),
        createdFiles: List<File> = emptyList(),
    ) {
        for (file in createdFiles) {
            runCatching { if (file.exists()) file.delete() }
        }
        runCatching {
            if (destDir.exists()) {
                destDir.walkBottomUp().forEach { entry ->
                    if (entry != destDir && (entry.name.endsWith(".rubooks.tmp") || (entry.isFile && entry in createdFiles))) {
                        entry.delete()
                    }
                }
                destDir.deleteRecursively()
            }
        }
        var current = destDir.parentFile
        val stopCanonical = stopAtRoot?.let { runCatching { it.canonicalFile }.getOrDefault(it) }
        while (current != null) {
            val curCanonical = runCatching { current.canonicalFile }.getOrDefault(current)
            if (stopCanonical != null && curCanonical == stopCanonical) break
            val children = current.listFiles()
            if (children != null && children.isEmpty()) {
                if (!current.delete()) break
                current = current.parentFile
            } else {
                break
            }
        }
    }

    fun deleteFileRobust(context: Context, file: File): Boolean {
        if (!file.exists()) return true
        return runCatching {
            java.nio.file.Files.deleteIfExists(file.toPath())
            !file.exists()
        }.getOrElse { file.delete() || !file.exists() }
    }

    fun cleanupBookDirIfEmptyOfAudio(
        context: Context,
        dir: File,
        stopAtRoots: Set<String> = emptySet(),
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val dirCanon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        if (dirCanon in stopAtRoots) return
        val hasAudio = dir.walkTopDown().any { it.isFile && AudioFileFormats.isAudioFile(it.name) }
        if (hasAudio) return
        dir.listFiles()?.forEach { child ->
            if (child.isFile) {
                deleteFileRobust(context, child)
            } else if (child.isDirectory) {
                cleanupBookDirIfEmptyOfAudio(context, child, stopAtRoots)
            }
        }
        runCatching { dir.delete() }
        pruneEmptyAncestorDirs(dir.parentFile, stopAtRoots)
    }

    fun pruneEmptyAncestorDirs(startDir: File?, stopAtRoots: Set<String>) {
        var current = startDir
        while (current != null) {
            val canon = runCatching { current.canonicalPath }.getOrDefault(current.absolutePath)
            if (canon in stopAtRoots) break
            val children = current.listFiles()
            if (children != null && children.isEmpty()) {
                if (!runCatching { current.delete() }.getOrDefault(false)) break
                current = current.parentFile
            } else {
                break
            }
        }
    }

    fun collectMediaStoreUrisForFiles(context: Context, files: List<File>): List<Uri> = emptyList()
}
