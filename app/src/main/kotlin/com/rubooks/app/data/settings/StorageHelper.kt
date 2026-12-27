package com.rubooks.app.data.settings

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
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
 * Storage writability helpers accounting for Android 11+ Scoped Storage (FUSE / MediaProvider),
 * where `File.canWrite()` returns true even when file creation throws `EPERM`.
 */
object StorageAccessHelper {
    private const val TAG = "RuBooksStorage"

    /**
     * Tests real file creation inside [dir] (or its nearest existing parent) rather than POSIX `canWrite()`.
     */
    fun isDirectoryActuallyWritable(dir: File): Boolean {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) {
                return@runCatching false
            }
            if (!dir.isDirectory) return@runCatching false
            val probe = File(dir, ".rubooks_write_probe_${System.nanoTime()}.tmp")
            FileOutputStream(probe).use { out ->
                out.write(0x52)
                out.flush()
            }
            val deleted = probe.delete()
            if (!deleted && probe.exists()) {
                probe.deleteOnExit()
            }
            true
        }.getOrElse { err ->
            AppDebugLog.w(TAG, "Direct write probe failed for ${dir.absolutePath}: ${err.message}")
            false
        }
    }

    /**
     * Checks whether the app has broad filesystem write access:
     * - Android 11+ (API 30+): `Environment.isExternalStorageManager()`
     * - Android 8–10 (API 26–29): `WRITE_EXTERNAL_STORAGE` permission granted
     */
    fun hasAllFilesAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }

    /**
     * Resolves whether [dir] lives inside an Android public collection writable via MediaStore on API 29+.
     */
    fun resolveMediaStoreSpec(dir: File): MediaStoreRootSpec? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val extRoot = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
            ?: return null
        val targetPath = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        val prefix = extRoot.trimEnd(File.separatorChar) + File.separatorChar
        if (!targetPath.startsWith(prefix, ignoreCase = false)) return null

        val rel = targetPath.substring(prefix.length).replace('\\', '/').trim('/')
        val firstSeg = rel.substringBefore('/').lowercase()
        val collectionUri = when (firstSeg) {
            "audiobooks", "music", "podcasts" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            "download", "downloads" -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            else -> return null
        }
        return MediaStoreRootSpec(collectionUri = collectionUri, baseRelativePath = rel)
    }

    fun canWriteViaMediaStore(dir: File): Boolean = resolveMediaStoreSpec(dir) != null

    /**
     * Creates and commits a media file under [destDir] via Android MediaStore (`IS_PENDING`),
     * avoiding `EPERM` on `.tmp` files when `MANAGE_EXTERNAL_STORAGE` is not granted.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun writeFileViaMediaStore(
        context: Context,
        rootSpec: MediaStoreRootSpec,
        relSubDir: String,
        fileName: String,
        writer: (OutputStream) -> Unit,
    ): Uri {
        val cleanSub = relSubDir.trim('/').replace('\\', '/')
        val relativeDir = if (cleanSub.isEmpty()) {
            rootSpec.baseRelativePath
        } else {
            "${rootSpec.baseRelativePath}/$cleanSub"
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.MIME_TYPE, guessMimeType(fileName))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val itemUri = resolver.insert(rootSpec.collectionUri, values)
            ?: error("MediaStore отказал в создании файла $fileName в $relativeDir")

        try {
            resolver.openOutputStream(itemUri, "w")?.use { out ->
                writer(out)
                out.flush()
            } ?: error("Не удалось открыть поток записи MediaStore для $fileName")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            return itemUri
        } catch (t: Throwable) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw t
        }
    }

    /**
     * Deletes partial files and MediaStore entries created by a cancelled copy operation,
     * and prunes empty directories up to [stopAtRoot] (never deleting [stopAtRoot] itself).
     */
    fun cleanupCancelledCopy(
        context: Context?,
        destDir: File,
        stopAtRoot: File? = null,
        mediaUris: List<Uri> = emptyList(),
        createdFiles: List<File> = emptyList(),
    ) {
        if (context != null && mediaUris.isNotEmpty()) {
            val resolver = context.contentResolver
            for (uri in mediaUris) {
                runCatching { resolver.delete(uri, null, null) }
            }
        }
        for (file in createdFiles) {
            runCatching { if (file.exists()) file.delete() }
        }
        runCatching {
            if (destDir.exists()) {
                destDir.walkBottomUp().forEach { entry ->
                    if (entry != destDir && (entry.name.endsWith(".rubooks.tmp") || entry.isFile && entry in createdFiles)) {
                        entry.delete()
                    }
                }
                destDir.deleteRecursively()
            }
        }
        // Clean up empty intermediate folders (e.g. empty Author folder) without removing rootDir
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

    /**
     * Deletes [file] via direct filesystem call or MediaStore fallback.
     */
    fun deleteFileRobust(context: Context, file: File): Boolean {
        if (!file.exists()) return true
        if (runCatching { file.delete() }.getOrDefault(false)) return true
        if (!file.exists()) return true
        val path = file.absolutePath
        val uris = buildList {
            add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            }
            add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Files.getContentUri("external"))
        }
        for (uri in uris) {
            val rows = runCatching {
                context.contentResolver.delete(uri, "_data = ?", arrayOf(path))
            }.getOrDefault(0)
            if (rows > 0 || !file.exists()) return true
        }
        return !file.exists()
    }

    /**
     * Deletes remaining non-audio files and empty directories under [dir] if no audio tracks remain.
     */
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

    /**
     * Removes empty parent directories (such as an empty author folder) without deleting any root in [stopAtRoots].
     */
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

    /**
     * Resolves MediaStore content URIs for existing files so `MediaStore.createDeleteRequest` can request
     * user-approved deletion on Android 11+ when `MANAGE_EXTERNAL_STORAGE` is not granted.
     */
    fun collectMediaStoreUrisForFiles(context: Context, files: List<File>): List<Uri> {
        if (files.isEmpty()) return emptyList()
        val resolver = context.contentResolver
        val collections = buildList {
            add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            }
            add(MediaStore.Files.getContentUri("external"))
        }
        val result = LinkedHashSet<Uri>()
        for (file in files) {
            if (!file.exists()) continue
            val candidates = listOfNotNull(
                file.absolutePath,
                runCatching { file.canonicalPath }.getOrNull(),
            ).distinct()
            var found = false
            for (collection in collections) {
                if (found) break
                for (path in candidates) {
                    runCatching {
                        resolver.query(
                            collection,
                            arrayOf(MediaStore.MediaColumns._ID),
                            "_data = ?",
                            arrayOf(path),
                            null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val id = cursor.getLong(0)
                                result.add(ContentUris.withAppendedId(collection, id))
                                found = true
                            }
                        }
                    }
                    if (found) break
                }
            }
        }
        return result.toList()
    }

    private fun guessMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4b", "m4a", "aac" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "wma" -> "audio/x-ms-wma"
        else -> "audio/mpeg"
    }
}
