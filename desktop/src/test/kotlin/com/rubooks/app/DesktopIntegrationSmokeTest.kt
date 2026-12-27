package com.rubooks.app

import android.database.sqlite.SQLiteDatabase
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.ManagedTaskStatus
import com.rubooks.app.data.torrents.TorrentClientType
import com.rubooks.app.player.SonicTimeStretcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libtorrent4j.LibTorrent
import java.io.File
import java.util.UUID

class DesktopIntegrationSmokeTest {

    @Test
    fun desktopSourcesReplacePhonePhrasesWithComputer() {
        val genRoot = File("build/generated/sharedAppKotlin")
        assertTrue("Generated shared Kotlin sources directory must exist", genRoot.isDirectory)

        val catalogScreen = File(genRoot, "com/rubooks/app/ui/screens/CatalogScreen.kt").readText(Charsets.UTF_8)
        assertTrue(catalogScreen.contains("Скачать на компьютер"))
        assertTrue(catalogScreen.contains("Скачать 2 главы на компьютер"))
        assertTrue(catalogScreen.contains("На компьютере"))
        assertFalse(catalogScreen.contains("Скачать на телефон"))

        val remoteBrowser = File(genRoot, "com/rubooks/app/ui/components/RemoteBrowserComponents.kt").readText(Charsets.UTF_8)
        assertTrue(remoteBrowser.contains("\"На компьютер\""))
        assertTrue(remoteBrowser.contains("\"На компьютере\""))
        assertFalse(remoteBrowser.contains("\"На телефон\""))

        val libScreen = File(genRoot, "com/rubooks/app/ui/screens/LibrarySettingsScreens.kt").readText(Charsets.UTF_8)
        assertTrue(libScreen.contains("\"Компьютер\""))
        assertFalse(libScreen.contains("\"Телефон\""))
    }

    @Test
    fun sqliteJdbcReadsSchemaV2CatalogAndCovers() = runBlocking {
        val catFile = File("../releases/rubooks_catalog.db").canonicalFile
        val covFile = File("../releases/covers.db").canonicalFile
        if (!catFile.exists()) return@runBlocking

        SQLiteDatabase.openDatabase(
            catFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        ).use { db ->
            val total = db.rawQuery("SELECT COUNT(*) FROM cached_topics", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            assertTrue("Expected > 100,000 books in rubooks_catalog.db, got $total", total > 100_000)

            val cyrUpper = db.rawQuery("SELECT UPPER('125 Мб')", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
            assertEquals("125 МБ", cyrUpper)
        }

        if (covFile.exists()) {
            SQLiteDatabase.openDatabase(
                covFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use { cdb ->
                val sampleBlob = cdb.rawQuery(
                    "SELECT b.webp FROM cover_map m JOIN cover_blobs b ON b.blob_id = m.blob_id LIMIT 1",
                    null,
                ).use { c ->
                    if (c.moveToFirst()) c.getBlob(0) else null
                }
                assertNotNull("Expected non-null WebP blob from covers.db Schema v2", sampleBlob)
                assertTrue(sampleBlob!!.size > 64)
                val decoded = android.graphics.BitmapFactory.decodeByteArray(sampleBlob, 0, sampleBlob.size)
                assertNotNull("Skia BitmapFactory must decode WebP cover from covers.db", decoded)
                assertTrue(decoded!!.width > 16 && decoded.height > 16)
                decoded.recycle()
            }
        }
    }

    @Test
    fun libtorrent4jWindowsNativeLoadsCleanly() {
        com.rubooks.app.desktop.DesktopNativeLoader.ensureLibtorrentLoaded()
        val ver = LibTorrent.version()
        assertNotNull(ver)
        assertTrue("Unexpected libtorrent version: $ver", ver.isNotBlank())
    }

    @Test
    fun dpapiSecretStoreRoundtripAndSonicStretcher() {
        val app = RuBooksApp().apply { onCreate() }
        val store = com.rubooks.app.data.settings.KeystoreServerSecretStore(app)
        store.setPassword("win11_test_srv", "СекретныйПароль!2026")
        assertEquals("СекретныйПароль!2026", store.getPassword("win11_test_srv"))
        store.deletePassword("win11_test_srv")
        assertEquals("", store.getPassword("win11_test_srv"))

        val stretcher = SonicTimeStretcher(sampleRate = 48_000, channels = 2)
        val input = ShortArray(48_000 * 2) { idx -> ((idx % 200) * 80).toShort() }
        val fast = stretcher.processInterleaved(input, input.size, speed = 1.5f, volumeGain = 0.9f)
        assertTrue("1.5x stretched audio should be shorter than input", fast.isNotEmpty() && fast.size < input.size)
        stretcher.reset()
        val slow = stretcher.processInterleaved(input, input.size, speed = 0.8f, volumeGain = 1.0f)
        assertTrue("0.8x stretched audio should be longer than half input", slow.size > input.size / 2)
    }

    @Test
    fun bindLocalProfileTo03TrackerAndSync() = runBlocking {
        val profileFile = File("../tools/rubooks-settings-win11-0.3.json").canonicalFile
        if (!profileFile.exists()) return@runBlocking

        val app = RuBooksApp().apply { onCreate() }
        val container = app.container

        // 1. Импортируем профиль с активным сервером 192.168.0.3 (Работа 0.3: qBittorrent:8888 + SMB)
        val rawJson = profileFile.readText(Charsets.UTF_8)
        val importRes = container.settingsRepository.importSettingsFromJson(rawJson)
        assertTrue("Import of 0.3 tracker profile failed: ${importRes.exceptionOrNull()?.message}", importRes.isSuccess)

        val snap = container.settingsRepository.getSnapshot()
        assertEquals("tsm_work_qbit", snap.activeManagedServerId)
        assertEquals("srv_work_qbit", snap.activeServerId)
        val workProfile = snap.activeManagedServer
        assertNotNull(workProfile)
        assertEquals("192.168.0.3", workProfile!!.host)
        assertEquals(8888, workProfile.port)

        // 2. Если 192.168.0.3 доступен в текущей локальной сети — проверяем qBittorrent API, SMB и синхронизируем раздачи
        val apiTest = container.qBittorrentAdapter.testConnection(workProfile, "")
        if (apiTest.isSuccess) {
            println("0.3 qBittorrent API OK: ${apiTest.getOrNull()}")
            val completedCfg = snap.toCompletedSmbConfig()
            assertNotNull(completedCfg)
            val smbTest = container.smbWatchClient.testReadFolder(completedCfg!!)
            assertTrue("SMB \\\\192.168.0.3\\toorent_ready\\_AudioBook failed: ${smbTest.exceptionOrNull()?.message}", smbTest.isSuccess)
            println("0.3 SMB _AudioBook OK: ${smbTest.getOrNull()}")

            // Привязываем уже запущенные на 192.168.0.3:8888 аудиокниги к локальной базе RuBooks
            val catFile = File("../releases/rubooks_catalog.db").canonicalFile
            val liveTasks = container.qBittorrentAdapter.listTasks(workProfile, "", emptySet()).getOrDefault(emptyList())
            val existingByHash = container.userDatabase.getManagedTasks().associateBy { it.infoHash.lowercase() }

            if (catFile.exists() && liveTasks.isNotEmpty()) {
                SQLiteDatabase.openDatabase(
                    catFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                ).use { catDb ->
                    for (rt in liveTasks) {
                        val hash = rt.infoHash.lowercase().trim()
                        if (hash.length != 40) continue

                        val topicId = catDb.rawQuery(
                            "SELECT topic_id FROM cached_topics WHERE LOWER(magnet_url) LIKE ? LIMIT 1",
                            arrayOf("%$hash%"),
                        ).use { c ->
                            if (c.moveToFirst()) c.getString(0) else ""
                        }
                        if (topicId.isBlank()) continue
                        val catBook = container.catalogRepository.getBookById(topicId) ?: continue
                        val prev = existingByHash[hash]
                        val relFromRoot = rt.contentPath
                            .replace('/', '\\')
                            .removePrefix("T:\\toorent_ready\\_AudioBook\\")
                            .trim('\\')
                        val now = System.currentTimeMillis()
                        val rec = ManagedTorrentTaskRecord(
                            taskUid = prev?.taskUid ?: "tsm_${UUID.randomUUID()}",
                            topicId = catBook.topicId,
                            serverId = workProfile.id,
                            clientType = TorrentClientType.QBITTORRENT,
                            remoteTaskId = rt.remoteTaskId.ifBlank { hash },
                            infoHash = hash,
                            title = catBook.title,
                            author = catBook.author,
                            genre = catBook.category,
                            bookType = BookMediaType.AUDIOBOOK,
                            coverUrl = catBook.coverUrl,
                            magnetUrl = catBook.magnetUrl.orEmpty(),
                            templateId = "preset_author",
                            relativePath = relFromRoot.ifBlank { catBook.author },
                            targetSavePath = rt.savePath,
                            contentPath = rt.contentPath,
                            smbRelativePath = relFromRoot,
                            totalBytes = rt.totalBytes,
                            downloadedBytes = rt.downloadedBytes,
                            progress = rt.progress,
                            downloadSpeedBps = rt.downloadSpeedBps,
                            uploadSpeedBps = rt.uploadSpeedBps,
                            numSeeds = rt.numSeeds,
                            numPeers = rt.numPeers,
                            status = rt.status,
                            isDispatched = true,
                            createdAtMs = prev?.createdAtMs ?: now,
                            completedAtMs = if (rt.progress >= 0.999f) (prev?.completedAtMs?.takeIf { it > 0L } ?: now) else 0L,
                            updatedAtMs = now,
                        )
                        container.userDatabase.upsertManagedTask(rec)
                        println("Linked 0.3 torrent [${catBook.topicId}] ${catBook.author} — ${catBook.title} (hash=$hash)")
                    }
                }
            }

            container.torrentStorageManager.syncTasks(workProfile.id)
            container.homeServerManager.checkCompletedFolder(notifyNewReady = false, forceFullScan = true)
            val remoteCount = container.homeServerManager.remoteBooks.value.size
            val linkedCount = container.userDatabase.getManagedTasks().count { it.serverId == workProfile.id }
            println("0.3 sync summary: remoteBooks=$remoteCount, linkedManagedTasks=$linkedCount")
            assertTrue("Expected remote books scanned from 0.3 SMB share", remoteCount > 0)
        }

        // 3. Проверяем автосинхронизацию истории через \\192.168.0.22\Exchange\_Sync
        assertTrue("historySyncEnabled should be true after importing win11 profile", snap.historySyncEnabled)
        assertEquals("\\\\192.168.0.22\\Exchange\\_Sync", snap.historySyncPrimaryUnc)
        assertEquals("\\\\192.168.1.4\\Exchange\\_Sync", snap.historySyncSecondaryUnc)
        val syncRes = container.historySyncManager.syncNow(pushLocal = true, pullRemote = true, forceHostProbe = true)
        if (File("\\\\192.168.0.22\\Exchange\\_Sync").exists()) {
            assertTrue("History sync to 0.22\\_Sync failed: ${syncRes.exceptionOrNull()?.message}", syncRes.isSuccess)
            val r = syncRes.getOrThrow()
            println("0.22 HistorySync OK: host=${r.hostLabel}, pushedPos=${r.pushedPositions}, pushedRatings=${r.pushedRatings}, peers=${r.peersFound}")
        }
    }
}
