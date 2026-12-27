import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xskip-metadata-version-check",
        )
    }
}

val excludedAndroidOnlyFiles = setOf(
    "MainActivity.kt",
    "RuBooksApp.kt",
    "AppUpdater.kt",
    "ServerSecretStore.kt",
    "StorageHelper.kt",
    "HomeServerCheckWorker.kt",
    "AudioPlayerController.kt",
    "PlaybackService.kt",
    "SmbAudioDataSource.kt",
    "BatteryOptimizationHelper.kt",
    "TorrentDownloadService.kt",
    "Theme.kt",
)

val desktopRussianReplacements = listOf(
    // Сохраняем поиск по ключевым словам в Настройках и для «компьютер»/«пк», и для «телефон»
    "\"wifi\", \"телефон\"" to "\"wifi\", \"компьютер\", \"пк\", \"телефон\"",
    // Склонения «Телефон» -> «Компьютер» (с учётом регистра)
    "Телефоне" to "Компьютере",
    "телефоне" to "компьютере",
    "Телефонах" to "Компьютерах",
    "телефонах" to "компьютерах",
    "Телефонов" to "Компьютеров",
    "телефонов" to "компьютеров",
    "Телефона" to "Компьютера",
    "телефона" to "компьютера",
    "Телефону" to "Компьютеру",
    "телефону" to "компьютеру",
    "Телефоном" to "Компьютером",
    "телефоном" to "компьютером",
    "Телефоны" to "Компьютеры",
    "телефоны" to "компьютеры",
    "Телефон" to "Компьютер",
    "телефон" to "компьютер",
    // Замена иконок смартфона на иконку монитора ПК
    "androidx.compose.material.icons.rounded.PhoneAndroid" to "androidx.compose.material.icons.rounded.Computer",
    "androidx.compose.material.icons.rounded.Smartphone" to "androidx.compose.material.icons.rounded.Computer",
    "Icons.Rounded.PhoneAndroid" to "Icons.Rounded.Computer",
    "Icons.Rounded.Smartphone" to "Icons.Rounded.Computer",
    // Windows 11 Native SMB3 UNC SSPI fast-path & fallback in SmbWatchClient
    "    suspend fun testConnection(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {\n        clearNegativeHostCache(config.host)" to
        "    suspend fun testConnection(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.testConnection(config)?.let { return@withContext it } }\n        clearNegativeHostCache(config.host)",
    "    suspend fun testReadFolder(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {" to
        "    suspend fun testReadFolder(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.testReadFolder(config)?.let { return@withContext it } }",
    "    suspend fun ensureDirectory(config: SmbWatchConfig, extraSubPath: String): Boolean = withContext(Dispatchers.IO) {" to
        "    suspend fun ensureDirectory(config: SmbWatchConfig, extraSubPath: String): Boolean = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.ensureDirectory(config, extraSubPath)?.let { return@withContext it } }",
    "    ): Result<String> = withContext(Dispatchers.IO) {\n        runCatching {\n            withDiskShare(config) { disk, subDir, _ ->\n                if (subDir.isNotEmpty()) {\n                    ensureDirectoryHierarchy(disk, subDir)\n                }\n                val targetPath = joinSmbPath(subDir, fileName)" to
        "    ): Result<String> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.writeMagnetFile(config, fileName, payload)?.let { return@withContext it } }\n        runCatching {\n            withDiskShare(config) { disk, subDir, _ ->\n                if (subDir.isNotEmpty()) {\n                    ensureDirectoryHierarchy(disk, subDir)\n                }\n                val targetPath = joinSmbPath(subDir, fileName)",
    "        val parentJob = kotlin.coroutines.coroutineContext[Job]\n        runCatching {\n            val totalBytes = files.sumOf" to
        "        val parentJob = kotlin.coroutines.coroutineContext[Job]\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.uploadFilesToShare(config, files, skipIfSameSize, parentJob, onProgress)?.let { return@withContext it } }\n        runCatching {\n            val totalBytes = files.sumOf",
    "        onProgress: (foldersScanned: Int, booksFound: Int) -> Unit = { _, _ -> },\n    ): Result<List<RemoteServerBook>> = runCatching {" to
        "        onProgress: (foldersScanned: Int, booksFound: Int) -> Unit = { _, _ -> },\n    ): Result<List<RemoteServerBook>> = (if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) WindowsNativeUncBridge.scanDirectoryTree(config, sourceId, cachedByRelPath, forceFullScan, skipTempFiles, parentJob, onProgress) else null) ?: runCatching {",
    "    suspend fun resolveBookFolderFiles(\n        config: SmbWatchConfig,\n    ): Result<Pair<List<RemoteServerAudioFile>, String?>> = withContext(Dispatchers.IO) {" to
        "    suspend fun resolveBookFolderFiles(\n        config: SmbWatchConfig,\n    ): Result<Pair<List<RemoteServerAudioFile>, String?>> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.resolveBookFolderFiles(config)?.let { return@withContext it } }",
    "            val totalBytes = files.sumOf { it.sizeBytes }.coerceAtLeast(1L)\n            val parentJob = kotlin.coroutines.coroutineContext[Job]\n\n            withDiskShare(config) { disk, _, _ ->" to
        "            val totalBytes = files.sumOf { it.sizeBytes }.coerceAtLeast(1L)\n            val parentJob = kotlin.coroutines.coroutineContext[Job]\n            if (canDirectWrite && WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.copyRemoteBook(config, remoteBook, destDir, parentJob, onProgress)?.let { return@withContext it } }\n\n            withDiskShare(config) { disk, _, _ ->",
    "    suspend fun listFilesInDirectory(\n        config: SmbWatchConfig,\n        extraSubDir: String = \"\",\n    ): Result<List<SmbApkCandidate>> = withContext(Dispatchers.IO) {" to
        "    suspend fun listFilesInDirectory(\n        config: SmbWatchConfig,\n        extraSubDir: String = \"\",\n    ): Result<List<SmbApkCandidate>> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.listFilesInDirectory(config, extraSubDir)?.let { return@withContext it } }",
    "    suspend fun readTextFileFromShare(\n        config: SmbWatchConfig,\n        remoteRelativePath: String,\n        maxBytes: Int = 512 * 1024,\n    ): Result<String> = withContext(Dispatchers.IO) {" to
        "    suspend fun readTextFileFromShare(\n        config: SmbWatchConfig,\n        remoteRelativePath: String,\n        maxBytes: Int = 512 * 1024,\n    ): Result<String> = withContext(Dispatchers.IO) {\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.readTextFileFromShare(config, remoteRelativePath, maxBytes)?.let { return@withContext it } }",
    "        val normPath = normalizeSubPath(relativePath)\n        if (normPath.isBlank()) return@withContext null\n        runCatching {" to
        "        val normPath = normalizeSubPath(relativePath)\n        if (normPath.isBlank()) return@withContext null\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.readSmallFileBytes(config, normPath, maxBytes)?.let { return@withContext it } }\n        runCatching {",
    "        val normFolder = normalizeSubPath(folderRelPath)\n        if (normFolder.isBlank()) return@withContext null\n        runCatching {" to
        "        val normFolder = normalizeSubPath(folderRelPath)\n        if (normFolder.isBlank()) return@withContext null\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.findCoverInRemoteFolder(config, normFolder)?.let { return@withContext it } }\n        runCatching {",
    "        if (oldClean.equals(newClean, ignoreCase = false)) {\n            return@withContext Result.success(newClean)\n        }\n        runCatching {" to
        "        if (oldClean.equals(newClean, ignoreCase = false)) {\n            return@withContext Result.success(newClean)\n        }\n        if (WindowsNativeUncBridge.shouldPreferNativeUnc(config)) { WindowsNativeUncBridge.renameDirectory(config, oldClean, newClean)?.let { return@withContext it } }\n        runCatching {",
)

val syncSharedAppSources by tasks.registering {
    val srcRoot = rootProject.file("app/src/main/kotlin")
    val outRoot = layout.buildDirectory.dir("generated/sharedAppKotlin")
    inputs.dir(srcRoot)
    inputs.property("replacementsHash", desktopRussianReplacements.hashCode())
    outputs.dir(outRoot)

    doLast {
        val targetRoot = outRoot.get().asFile
        if (targetRoot.exists()) {
            targetRoot.deleteRecursively()
        }
        srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name !in excludedAndroidOnlyFiles }
            .forEach { srcFile ->
                val relPath = srcFile.relativeTo(srcRoot).path
                val dstFile = File(targetRoot, relPath)
                dstFile.parentFile?.mkdirs()
                var content = srcFile.readText(Charsets.UTF_8).replace("\r\n", "\n")
                for ((from, to) in desktopRussianReplacements) {
                    if (content.contains(from)) {
                        content = content.replace(from, to)
                    }
                }
                dstFile.writeText(content, Charsets.UTF_8)
            }
    }
}

sourceSets {
    main {
        kotlin {
            srcDir("src/main/kotlin")
            srcDir(syncSharedAppSources)
        }
    }
}

tasks.withType<Copy>().configureEach {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation(libs.kotlinx.serialization.json)

    // Multiplatform DataStore Preferences Core
    implementation("androidx.datastore:datastore-preferences-core:1.2.1")

    // Coil 3 Image Loading (JVM Desktop)
    implementation(libs.coil3.compose)
    implementation(libs.coil3.network.okhttp)

    // OkHttp & SMB2/SMB3
    implementation(libs.okhttp)
    implementation(libs.smbj)
    implementation(libs.slf4j.simple)

    // Torrent Engine (libtorrent4j Windows x86_64)
    implementation(libs.libtorrent4j)
    implementation("org.libtorrent4j:libtorrent4j-windows:2.1.0-39")

    // SQLite JDBC for Catalog Schema v1/v2 & UserDatabase
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")

    // Audio tag & embedded cover extraction (MP3/M4B/M4A/FLAC/OGG/OPUS)
    implementation("net.jthink:jaudiotagger:3.0.1")

    // Windows Media Foundation / JavaFX Media + Pure-JVM Ogg/Opus/FLAC codecs
    implementation("org.openjfx:javafx-base:25.0.5:win")
    implementation("org.openjfx:javafx-graphics:25.0.5:win")
    implementation("org.openjfx:javafx-media:25.0.5:win")
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")
    implementation("com.googlecode.soundlibs:vorbisspi:1.0.3.3")
    implementation("org.jflac:jflac-codec:1.5.2")
    implementation("org.gagravarr:vorbis-java-core:0.8")
    implementation("club.minnced:opus-java:1.1.1")

    // JNA for Windows 11 DWM dark titlebar & Windows DPAPI secret protection
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")

    testImplementation(libs.junit)
}

compose.desktop {
    application {
        mainClass = "com.rubooks.app.DesktopMainKt"

        jvmArgs += listOf(
            "-Xmx2g",
            "-Dfile.encoding=UTF-8",
            "--enable-native-access=ALL-UNNAMED",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "RuBooks"
            packageVersion = "1.96.0"
            description = "RuBooks Desktop Audiobook Catalog, Torrent and SMB Player for Windows 11"
            vendor = "RuBooks"
            copyright = "Copyright (c) 2026 RuBooks"

            modules(
                "java.datatransfer",
                "java.desktop",
                "java.logging",
                "java.management",
                "java.naming",
                "java.net.http",
                "java.prefs",
                "java.scripting",
                "java.security.jgss",
                "java.security.sasl",
                "java.sql",
                "java.xml",
                "jdk.charsets",
                "jdk.crypto.cryptoki",
                "jdk.crypto.ec",
                "jdk.crypto.mscapi",
                "jdk.httpserver",
                "jdk.localedata",
                "jdk.unsupported",
                "jdk.unsupported.desktop",
                "jdk.zipfs",
            )

            windows {
                iconFile.set(rootProject.file("ico/rubooks.ico"))
                menuGroup = "RuBooks"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "9b2f7e84-54c1-4d38-9a2e-6d84c17e9201"
            }
        }

        buildTypes.release.proguard {
            isEnabled.set(false)
        }
    }
}
