package com.rubooks.app

import java.io.File

/**
 * Централизованный резолвер директорий данных RuBooks на Windows 11.
 * Поддерживает как стандартную установку (%LOCALAPPDATA%\RuBooks),
 * так и Portable-режим (папка data\ рядом с RuBooks.exe или флаг -Drubooks.portable=true).
 */
object DesktopPaths {
    val exeDirectory: File by lazy {
        val jpackageAppPath = System.getProperty("jpackage.app-path")
        if (!jpackageAppPath.isNullOrBlank()) {
            File(jpackageAppPath).parentFile ?: File(System.getProperty("user.dir"))
        } else {
            File(System.getProperty("user.dir"))
        }
    }

    val isPortable: Boolean by lazy {
        val prop = System.getProperty("rubooks.portable")?.equals("true", ignoreCase = true) == true
        prop ||
            File(exeDirectory, ".portable").exists() ||
            File(exeDirectory, "portable.txt").exists() ||
            File(exeDirectory, "data").isDirectory
    }

    val appDataRoot: File by lazy {
        val dir = if (isPortable) {
            File(exeDirectory, "data")
        } else {
            val localAppData = System.getenv("LOCALAPPDATA")
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
                ?: File(System.getProperty("user.home"), "AppData/Local")
            File(localAppData, "RuBooks")
        }
        dir.apply { mkdirs() }
    }

    val filesDir: File by lazy {
        File(appDataRoot, "files").apply { mkdirs() }
    }

    val cacheDir: File by lazy {
        File(appDataRoot, "cache").apply { mkdirs() }
    }

    val databasesDir: File by lazy {
        File(appDataRoot, "databases").apply { mkdirs() }
    }

    val dataStoreDir: File by lazy {
        File(appDataRoot, "datastore").apply { mkdirs() }
    }

    val prefsDir: File by lazy {
        File(appDataRoot, "shared_prefs").apply { mkdirs() }
    }

    val userHomeDir: File by lazy {
        File(System.getProperty("user.home"))
    }

    val publicDownloadsDir: File by lazy {
        val dl = File(userHomeDir, "Downloads")
        if (dl.exists()) dl else userHomeDir
    }

    /**
     * Возвращает внешнюю папку приложения; если рядом с RuBooks.exe (или в ../releases) лежат базы
     * rubooks_catalog.db / covers.db, позволяет подхватывать их автоматически без ручного импорта.
     */
    fun externalFilesDir(type: String?): File {
        if (type == null) {
            // Автопоиск портативной папки catalog рядом с исполняемым файлом
            val adjacentCatalog = File(exeDirectory, "catalog")
            if (adjacentCatalog.isDirectory && File(adjacentCatalog, "rubooks_catalog.db").exists()) {
                return exeDirectory
            }
            // При запуске из папки релиза или репозитория — проверяем соседние папки с базами
            val p1 = exeDirectory.parentFile
            val p2 = p1?.parentFile
            val devReleases = listOfNotNull(
                exeDirectory,
                File(exeDirectory, "releases"),
                p1,
                p1?.let { File(it, "releases") },
                p2,
                p2?.let { File(it, "releases") },
            ).firstOrNull { dir ->
                dir.isDirectory && File(dir, "rubooks_catalog.db").exists()
            }
            if (devReleases != null) {
                val linkParent = File(cacheDir, "dev_catalog_link")
                val linkCatalogDir = File(linkParent, "catalog").apply { mkdirs() }
                // Если в основном хранилище ещё нет своей копии базы, проксируем локальную только через Downloads/external
                val internalCatalogDb = File(filesDir, "catalog/rubooks_catalog.db")
                if (!internalCatalogDb.exists()) {
                    // Создаём жёсткие ссылки (hardlink) на одном томе за 0 мс и 0 МБ лишнего места!
                    for (dbName in listOf("rubooks_catalog.db", "covers.db", "covers_400q25.db")) {
                        val src = File(devReleases, dbName)
                        val dst = File(linkCatalogDir, dbName)
                        if (src.exists() && !dst.exists()) {
                            runCatching {
                                java.nio.file.Files.createLink(dst.toPath(), src.toPath())
                            }
                        }
                    }
                    if (File(linkCatalogDir, "rubooks_catalog.db").exists()) {
                        return linkParent
                    }
                }
            }
            return File(appDataRoot, "external").apply { mkdirs() }
        }
        if (type.equals("Books", ignoreCase = true)) {
            return if (isPortable) {
                File(appDataRoot, "Books").apply { mkdirs() }
            } else {
                File(publicDownloadsDir, "RuBooks/Books").apply { mkdirs() }
            }
        }
        return File(File(appDataRoot, "external"), type).apply { mkdirs() }
    }
}
