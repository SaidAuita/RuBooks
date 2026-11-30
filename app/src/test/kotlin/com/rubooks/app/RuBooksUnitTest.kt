package com.rubooks.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.DescriptionSpanStyle
import com.rubooks.app.data.catalog.RichDescriptionParser
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.RemoteServerCacheStore
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.InMemoryServerSecretStore
import com.rubooks.app.data.settings.OnboardingStep
import com.rubooks.app.data.settings.ServerConnectionStatus
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.WatchExportFormat
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrent.BookFolderMatcher
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.player.BookProgressHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuBooksUnitTest {
    @Test
    fun `naturalCompare orders chapters numerically`() {
        val raw = listOf("chapter_10.mp3", "chapter_2.mp3", "chapter_1.mp3", "chapter_20.mp3")
        val sorted = raw.sortedWith { a, b -> AudioFileFormats.naturalCompare(a, b) }
        assertEquals(
            listOf("chapter_1.mp3", "chapter_2.mp3", "chapter_10.mp3", "chapter_20.mp3"),
            sorted,
        )
    }

    @Test
    fun `isAudioFile detects supported audiobook formats`() {
        assertTrue(AudioFileFormats.isAudioFile("01.mp3"))
        assertTrue(AudioFileFormats.isAudioFile("Book.M4B"))
        assertTrue(AudioFileFormats.isAudioFile("track.opus"))
        assertFalse(AudioFileFormats.isAudioFile("cover.webp"))
        assertFalse(AudioFileFormats.isAudioFile("info.txt"))
    }

    @Test
    fun `extractFourDigitYear expands two-digit years and cleans duration`() {
        assertEquals("2005", CatalogRepository.extractFourDigitYear("Автор - Книга [2005, MP3]", "", ""))
        assertEquals("2005", CatalogRepository.extractFourDigitYear("Книга", "Год выпуска : 05", ""))
        assertEquals("2005", CatalogRepository.extractFourDigitYear("Книга", "", "21-Май-05"))
        assertEquals("21-Май-2005", CatalogRepository.formatRegistered("21-Май-05"))
        assertEquals("21-Май-2005 14:20", CatalogRepository.formatRegistered("21-Май-05 14:20"))
        assertEquals("21:13:25", CatalogRepository.cleanDuration("21:13:25 Описание : Текст"))
    }

    @Test
    fun `smb path parser handles UNC and smb URLs`() {
        assertEquals(Triple("server", "torrent_inbox", ""), SmbWatchConfig.parsePath("\\\\server\\torrent_inbox"))
        assertEquals(Triple("server", "torrent_inbox", "books"), SmbWatchConfig.parsePath("smb://server/torrent_inbox/books/"))
        assertEquals(Triple("192.168.1.50", "inbox", "ru/audio"), SmbWatchConfig.parsePath("//192.168.1.50/inbox/ru/audio"))
        assertNull(SmbWatchConfig.parsePath("onlyhost"))

        val cfg = SmbWatchConfig(host = "server", share = "torrent_inbox", subPath = "books")
        assertEquals("\\\\server\\torrent_inbox\\books", cfg.formattedUncPath())
    }

    @Test
    fun `nbns packet builder encodes server name correctly`() {
        val pkt = SmbWatchClient.buildNbnsQueryPacket("server")
        assertEquals(50, pkt.size) // 12 header + 34 encoded name + 4 QTYPE/QCLASS
        assertTrue(SmbWatchClient.isIpv4Literal("192.168.1.10"))
        assertFalse(SmbWatchClient.isIpv4Literal("server"))
    }

    @Test
    fun `resolveCompletedTarget inherits base credentials and matches server folders`() {
        val base = SmbWatchConfig(host = "server", share = "torrent_inbox", username = "said", password = "pwd")
        val rel = SmbWatchConfig.resolveCompletedTarget(base, "torrent_done/books")
        assertEquals("server", rel?.host)
        assertEquals("torrent_done", rel?.share)
        assertEquals("books", rel?.subPath)
        assertEquals("said", rel?.username)

        val unc = SmbWatchConfig.resolveCompletedTarget(base, "\\\\nas\\Audiobooks")
        assertEquals("nas", unc?.host)
        assertEquals("Audiobooks", unc?.share)

        val tracked = HomeTrackedBook(
            topicId = "6936764",
            title = "Винтеркей Серж - Ревизор: возвращение в СССР 66",
            author = "Винтеркей",
        )
        val remotes = listOf(
            RemoteServerBook(
                name = "Пелевин Виктор - A Sinistra",
                relativePath = "Пелевин Виктор - A Sinistra",
                isDirectory = true,
                totalSizeBytes = 1000L,
                files = listOf(RemoteServerAudioFile("a.mp3", "a.mp3", 1000L)),
            ),
            RemoteServerBook(
                name = "Ревизор возвращение в СССР 66 [Сергей Уделов, 2026, MP3]",
                relativePath = "Ревизор возвращение в СССР 66 [Сергей Уделов, 2026, MP3]",
                isDirectory = true,
                totalSizeBytes = 2000L,
                files = listOf(RemoteServerAudioFile("01.mp3", "01.mp3", 2000L)),
            ),
        )
        val matched = BookFolderMatcher.findMatch(tracked, remotes)
        assertEquals("Ревизор возвращение в СССР 66 [Сергей Уделов, 2026, MP3]", matched?.name)
    }

    @Test
    fun `formatDescription removes tracker boilerplate and splits content`() {
        val raw = "О пользе алкоголизма Год выпуска : 2026 Автор : Булгаков Исполнитель : Горевой " +
            "Издательство : Литрес Время звучания : 02:09:03 Описание : Яркое созвездие сатиры. " +
            "Содержание Бутон Караул Набор в группу «Хранители» - Помогите сохранить редкие раздачи"
        val clean = CatalogRepository.formatDescription(raw)
        assertTrue(clean.contains("Яркое созвездие сатиры."))
        assertTrue(clean.contains("**Содержание:**\n"))
        assertTrue(clean.contains("**Издательство:** Литрес"))
        assertFalse(clean.contains("Время звучания"))
        assertFalse(clean.contains("Хранители"))
    }

    @Test
    fun `richDescriptionParser tokenizes bold accent, italic, bullets and strips legacy artifacts`() {
        val raw = "**Метка: Издательство:** Союз\n" +
            "**Метка: Переводчик/Перевод** — не указано\n\n" +
            "**Содержание:**\n" +
            "• Вступление\n" +
            "*Примечание: 32 kbps*"
        val tokens = RichDescriptionParser.tokenize(raw)
        assertFalse(tokens.any { it.text.contains("Метка") || it.text.contains("не указано") })
        assertTrue(tokens.any { it.style == DescriptionSpanStyle.BOLD_ACCENT && it.text.contains("Издательство:") })
        assertTrue(tokens.any { it.style == DescriptionSpanStyle.BOLD_ACCENT && it.text == "Содержание:" })
        assertTrue(tokens.any { it.style == DescriptionSpanStyle.BULLET_MARKER && it.text == "• " })
        assertTrue(tokens.any { it.style == DescriptionSpanStyle.ITALIC && it.text == "Примечание: 32 kbps" })
    }

    @Test
    fun `watch target and server tab labels reflect configured host`() {
        val smbSettings = AppSettings(watchTargetMode = WatchTargetMode.SMB, smbHost = "192.168.1.30")
        assertEquals("192.168.1.30", smbSettings.watchTargetHostLabel())
        assertEquals("192.168.1.30", smbSettings.serverTabLabel())

        val blankSmb = AppSettings(watchTargetMode = WatchTargetMode.SMB, smbHost = "")
        assertEquals("сервер", blankSmb.watchTargetHostLabel())
        assertEquals("Сервер SMB", blankSmb.serverTabLabel())

        val streamUri = SmbStreamUri.buildString("Books\\Булгаков Михаил - Бег\\01.mp3", "01.mp3", 123456L)
        assertTrue(SmbStreamUri.isSmbUri(streamUri))
        assertEquals("Books\\Булгаков Михаил - Бег\\01.mp3", SmbStreamUri.parseRelativePath(streamUri))
    }

    @Test
    fun `bookProgressHelper cycles speed, formats codec labels and calculates book progress`() {
        assertEquals(1.25f, BookProgressHelper.nextSpeed(1.0f))
        assertEquals(0.8f, BookProgressHelper.nextSpeed(2.0f))
        assertEquals("MP3 128k", BookProgressHelper.formatCodecFromMime("audio/mpeg", 128_000, "01.mp3"))
        assertEquals("OPUS", BookProgressHelper.formatCodecFromMime("audio/opus", -1, "01.opus"))
        assertEquals("M4B", BookProgressHelper.formatCodecFromMime(null, -1, "book.m4b"))

        val chapters = listOf(
            LocalChapter(0, "ch1", "01.mp3", 1000L),
            LocalChapter(1, "ch2", "02.mp3", 1000L),
        )
        val stats = BookProgressHelper.compute(chapters, currentIndex = 1, positionMs = 30_000L, durationMs = 60_000L)
        assertEquals(75, stats.percent)
        assertEquals(120_000L, stats.estimatedTotalMs)
        assertEquals(90_000L, stats.estimatedReadMs)
        assertEquals(30_000L, stats.estimatedRemainingMs)
    }

    @Test
    fun `buildOrderSql handles ascending and descending sort directions`() {
        assertTrue(CatalogRepository.buildOrderSql(SortOrder.SEEDERS, sortAscending = false).contains("c.seeders DESC"))
        assertTrue(CatalogRepository.buildOrderSql(SortOrder.SEEDERS, sortAscending = true).contains("c.seeders ASC"))
        assertEquals("c.title COLLATE NOCASE ASC", CatalogRepository.buildOrderSql(SortOrder.TITLE, sortAscending = true))
        assertEquals("c.title COLLATE NOCASE DESC", CatalogRepository.buildOrderSql(SortOrder.TITLE, sortAscending = false))
        assertEquals("CAST(c.topic_id AS INTEGER) DESC", CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = false))
        assertEquals("CAST(c.topic_id AS INTEGER) ASC", CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = true))
        val perfAsc = CatalogRepository.buildOrderSql(SortOrder.PERFORMER, sortAscending = true)
        assertTrue(perfAsc.contains("COALESCE(d.performer, '') COLLATE NOCASE ASC"))
        assertTrue(perfAsc.contains("CAST(c.topic_id AS INTEGER) DESC"))
    }

    @Test
    fun `seederFreshnessHelper picks latest between DB and user check and respects ttl`() {
        val dbTs = SeederFreshnessHelper.parseIsoTimestampMs("2026-11-29T12:00:00Z")
        assertTrue(dbTs > 0L)
        assertTrue(SeederFreshnessHelper.formatShortDate(dbTs).endsWith("2026"))
        assertTrue(SeederFreshnessHelper.formatDateTime(dbTs).contains(".2026 "))

        // Within 24h from DB build -> fresh DB values
        val dbFresh = SeederFreshnessHelper.resolve(
            bookSeeders = 33,
            bookLeechers = 1,
            catalogBuiltAtMs = dbTs,
            liveCheck = null,
            freshnessHours = 24,
            nowMs = dbTs + 6 * 3_600_000L,
        )
        assertTrue(dbFresh.isFresh)
        assertFalse(dbFresh.isFromLiveCheck)
        assertEquals(33, dbFresh.seeders)

        // Past 24h -> stale (gray badge), unless live check is newer
        val staleDb = SeederFreshnessHelper.resolve(
            bookSeeders = 33,
            bookLeechers = 1,
            catalogBuiltAtMs = dbTs,
            liveCheck = null,
            freshnessHours = 24,
            nowMs = dbTs + 30 * 3_600_000L,
        )
        assertFalse(staleDb.isFresh)

        // Newer live check overrides stale DB and becomes fresh again
        val liveCheck = SavedSeederCheck("123", seeders = 40, leechers = 2, source = "bt4.t-ru.org", checkedAtMs = dbTs + 29 * 3_600_000L)
        val withLive = SeederFreshnessHelper.resolve(
            bookSeeders = 33,
            bookLeechers = 1,
            catalogBuiltAtMs = dbTs,
            liveCheck = liveCheck,
            freshnessHours = 24,
            nowMs = dbTs + 30 * 3_600_000L,
        )
        assertTrue(withLive.isFresh)
        assertTrue(withLive.isFromLiveCheck)
        assertEquals(40, withLive.seeders)

        // Monthly catalog update newer than old liveCheck wins!
        val newerMonthlyDbTs = dbTs + 35 * 3_600_000L
        val withMonthlyUpdate = SeederFreshnessHelper.resolve(
            bookSeeders = 55,
            bookLeechers = 3,
            catalogBuiltAtMs = newerMonthlyDbTs,
            liveCheck = liveCheck,
            freshnessHours = 24,
            nowMs = newerMonthlyDbTs + 1 * 3_600_000L,
        )
        assertFalse(withMonthlyUpdate.isFromLiveCheck)
        assertEquals(55, withMonthlyUpdate.seeders)

        // Failed check (hasError=true) must NOT overwrite valid catalog seeders with 0/0
        val failedCheck = SavedSeederCheck("123", seeders = 0, leechers = 0, source = "", checkedAtMs = newerMonthlyDbTs + 2_000_000L, hasError = true)
        val afterError = SeederFreshnessHelper.resolve(
            bookSeeders = 105,
            bookLeechers = 6,
            catalogBuiltAtMs = newerMonthlyDbTs,
            liveCheck = failedCheck,
            freshnessHours = 24,
            nowMs = newerMonthlyDbTs + 3_000_000L,
        )
        assertFalse(afterError.isFromLiveCheck)
        assertEquals(105, afterError.seeders)
        assertEquals(6, afterError.leechers)

        // Peers-only t-ru.org announce check preserves leechers=-1 -> isPeersOnly
        val peersOnlyCheck = SavedSeederCheck("123", seeders = 30, leechers = -1, source = "bt4.t-ru.org", checkedAtMs = newerMonthlyDbTs + 4_000_000L, hasError = false)
        val resolvedPeersOnly = SeederFreshnessHelper.resolve(
            bookSeeders = 105,
            bookLeechers = 6,
            catalogBuiltAtMs = newerMonthlyDbTs,
            liveCheck = peersOnlyCheck,
            freshnessHours = 24,
            nowMs = newerMonthlyDbTs + 4_100_000L,
        )
        assertTrue(resolvedPeersOnly.isFromLiveCheck)
        assertTrue(resolvedPeersOnly.isPeersOnly)
        assertEquals(30, resolvedPeersOnly.seeders)
        assertEquals(-1, resolvedPeersOnly.leechers)
    }

    private class InMemoryPreferencesDataStore(
        initial: Preferences = emptyPreferences(),
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(initial)
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }

    @Test
    fun `legacy SMB settings migrate to Dom profile and skip onboarding`() = runTest {
        val store = InMemoryPreferencesDataStore()
        store.edit { prefs ->
            prefs[stringPreferencesKey("smb_host")] = "192.168.1.30"
            prefs[stringPreferencesKey("smb_share")] = "torrent"
            prefs[stringPreferencesKey("smb_sub_path")] = ".torrent_inbox"
            prefs[stringPreferencesKey("smb_username")] = "said"
            prefs[stringPreferencesKey("smb_password")] = "secret123"
            prefs[stringPreferencesKey("smb_completed_path")] = "torrent_done/books"
            prefs[stringPreferencesKey("watch_target_mode")] = WatchTargetMode.SMB.name
            prefs[stringPreferencesKey("watch_export_format")] = WatchExportFormat.TORRENT.name
        }

        val secretStore = InMemoryServerSecretStore()
        val repo = SettingsRepository(
            store = store,
            secretStore = secretStore,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )

        val snap = repo.getSnapshot()
        assertTrue(snap.isLoaded)
        assertTrue(snap.onboardingCompleted)
        assertEquals(1, snap.servers.size)
        val dom = snap.servers.first()
        assertEquals("Дом", dom.name)
        assertEquals("192.168.1.30", dom.host)
        assertEquals("torrent", dom.share)
        assertEquals(".torrent_inbox", dom.inboxSubPath)
        assertEquals("torrent_done/books", dom.completedPath)
        assertEquals(WatchExportFormat.TORRENT, dom.exportFormat)
        assertEquals(dom.id, snap.activeServerId)
        assertEquals("secret123", snap.smbPassword)
        assertEquals("secret123", secretStore.getPassword(dom.id))

        val rawPrefs = store.data.first()
        assertNull(rawPrefs[stringPreferencesKey("smb_password")])
    }

    @Test
    fun `fresh install starts wizard, persists step across restart and manages multiple servers`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val secretStore = InMemoryServerSecretStore()

        val repo1 = SettingsRepository(
            store = store,
            secretStore = secretStore,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )

        val initial = repo1.getSnapshot()
        assertFalse(initial.onboardingCompleted)
        assertEquals(OnboardingStep.WELCOME, initial.onboardingStep)
        assertNull(initial.activeServerId)
        assertFalse(initial.hasActiveWatchTarget)

        repo1.setDownloadFolder("/storage/emulated/0/CustomAudio")
        repo1.setOnboardingUseServer(true)
        repo1.setOnboardingStep(OnboardingStep.SERVER_SETUP)

        // Simulate app restart with a brand-new SettingsRepository reading the same persisted store
        val repo2 = SettingsRepository(
            store = store,
            secretStore = secretStore,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        val resumed = repo2.getSnapshot()
        assertFalse(resumed.onboardingCompleted)
        assertEquals(OnboardingStep.SERVER_SETUP, resumed.onboardingStep)
        assertEquals("/storage/emulated/0/CustomAudio", resumed.downloadFolderPath)

        val dom = repo2.saveServerProfile(
            ServerDraft(
                name = "Дом",
                host = "192.168.1.30",
                share = "torrent",
                inboxSubPath = ".torrent_inbox",
                username = "said",
                password = "dom_password",
                completedPath = "books",
                exportFormat = WatchExportFormat.TORRENT,
                setAsActive = true,
            ),
        )
        repo2.updateServerStatus(dom.id, ServerConnectionStatus.CONNECTED, "OK")
        repo2.completeOnboarding()

        val work = repo2.saveServerProfile(
            ServerDraft(
                name = "Работа",
                host = "192.168.10.50",
                share = "work_torrent",
                username = "user",
                password = "work_password",
                completedPath = "done",
                exportFormat = WatchExportFormat.MAGNET,
                setAsActive = false,
            ),
        )

        var afterSave = repo2.getSnapshot()
        assertTrue(afterSave.onboardingCompleted)
        assertEquals(2, afterSave.servers.size)
        assertEquals(dom.id, afterSave.activeServerId)
        assertEquals("dom_password", afterSave.smbPassword)

        // Switch to Work server
        repo2.setActiveServer(work.id)
        afterSave = repo2.getSnapshot()
        assertEquals(work.id, afterSave.activeServerId)
        assertEquals("192.168.10.50", afterSave.smbHost)
        assertEquals("work_password", afterSave.smbPassword)

        // Switch to Phone-only mode ("Без сервера")
        repo2.setActiveServer(null)
        afterSave = repo2.getSnapshot()
        assertNull(afterSave.activeServerId)
        assertFalse(afterSave.hasActiveWatchTarget)
        assertEquals("", afterSave.smbHost)

        // Duplicate and delete
        val copy = repo2.duplicateServerProfile(dom.id)
        assertNotNull(copy)
        assertEquals("Дом (копия)", copy?.name)
        assertEquals("dom_password", secretStore.getPassword(copy!!.id))

        repo2.deleteServerProfile(work.id)
        assertEquals("", secretStore.getPassword(work.id))
        assertEquals(2, repo2.getSnapshot().servers.size)

        // Persist server list preferences
        assertEquals(ServerBookSortOrder.RECENT, repo2.getSnapshot().serverSortOrder)
        assertFalse(repo2.getSnapshot().serverOnlyFolders)
        repo2.setServerSortOrder(ServerBookSortOrder.SIZE)
        repo2.setServerOnlyFolders(true)
        assertEquals(ServerBookSortOrder.SIZE, repo2.getSnapshot().serverSortOrder)
        assertTrue(repo2.getSnapshot().serverOnlyFolders)
    }

    @Test
    fun `remoteServerBooksHelper sorts by recent date and filters folders`() {
        val list = listOf(
            RemoteServerBook("OldFolder", "OldFolder", isDirectory = true, totalSizeBytes = 500, files = emptyList(), modifiedAtMs = 1000L),
            RemoteServerBook("RootTrack", "RootTrack.mp3", isDirectory = false, totalSizeBytes = 200, files = emptyList(), modifiedAtMs = 5000L),
            RemoteServerBook("NewFolder", "NewFolder", isDirectory = true, totalSizeBytes = 300, files = emptyList(), modifiedAtMs = 3000L),
        )
        val recentAll = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = false, ServerBookSortOrder.RECENT)
        assertEquals(listOf("RootTrack", "NewFolder", "OldFolder"), recentAll.map { it.name })

        val recentFolders = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = true, ServerBookSortOrder.RECENT)
        assertEquals(listOf("NewFolder", "OldFolder"), recentFolders.map { it.name })

        val bySizeFolders = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = true, ServerBookSortOrder.SIZE)
        assertEquals(listOf("OldFolder", "NewFolder"), bySizeFolders.map { it.name })

        val byName = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = false, ServerBookSortOrder.NAME)
        assertEquals(listOf("NewFolder", "OldFolder", "RootTrack"), byName.map { it.name })
    }

    @Test
    fun `settings export and import roundtrip preserves servers passwords folders and filters`() = runTest {
        val srcStore = InMemoryPreferencesDataStore()
        val srcSecrets = InMemoryServerSecretStore()
        val srcRepo = SettingsRepository(
            store = srcStore,
            secretStore = srcSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )

        srcRepo.setDownloadFolder("/storage/emulated/0/AudioBooks")
        srcRepo.addExtraLibraryFolder("/storage/emulated/0/Music/Books")
        srcRepo.setShowCovers(false)
        srcRepo.setWifiOnly(true)
        srcRepo.setSeederFreshnessHours(72)
        srcRepo.setPlaybackSpeed(1.5f)
        srcRepo.setServerSortOrder(ServerBookSortOrder.NAME)
        srcRepo.setServerOnlyFolders(true)
        val dom = srcRepo.saveServerProfile(
            ServerDraft(
                name = "Дом",
                host = "192.168.1.30",
                share = "torrent",
                inboxSubPath = ".inbox",
                username = "said",
                password = "secret_dom_pass",
                completedPath = "done",
                exportFormat = WatchExportFormat.TORRENT,
                setAsActive = true,
            ),
        )
        srcRepo.completeOnboarding()

        val exportedJson = srcRepo.exportSettingsToJson(appVersionName = "1.10", appVersionCode = 111)
        assertTrue(exportedJson.contains("secret_dom_pass"))
        assertTrue(exportedJson.contains("192.168.1.30"))

        val dstStore = InMemoryPreferencesDataStore()
        val dstSecrets = InMemoryServerSecretStore()
        val dstRepo = SettingsRepository(
            store = dstStore,
            secretStore = dstSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )

        val importResult = dstRepo.importSettingsFromJson(exportedJson)
        assertTrue(importResult.isSuccess)
        val summary = importResult.getOrThrow()
        assertEquals(1, summary.serverCount)
        assertEquals(1, summary.extraFolderCount)
        assertEquals("Дом", summary.activeServerName)

        val restored = dstRepo.getSnapshot()
        assertTrue(restored.onboardingCompleted)
        assertEquals("/storage/emulated/0/AudioBooks", restored.downloadFolderPath)
        assertEquals(setOf("/storage/emulated/0/Music/Books"), restored.extraLibraryFolders)
        assertFalse(restored.showCovers)
        assertTrue(restored.wifiOnly)
        assertEquals(72, restored.seederFreshnessHours)
        assertEquals(1.5f, restored.playbackSpeed)
        assertEquals(ServerBookSortOrder.NAME, restored.serverSortOrder)
        assertTrue(restored.serverOnlyFolders)
        assertEquals(dom.id, restored.activeServerId)
        assertEquals("secret_dom_pass", restored.smbPassword)
        assertEquals("secret_dom_pass", dstSecrets.getPassword(dom.id))
        assertEquals("\\\\192.168.1.30\\done", restored.smbCompletedPath)

        // Invalid or empty JSON is rejected safely
        assertTrue(dstRepo.importSettingsFromJson("").isFailure)
        assertTrue(dstRepo.importSettingsFromJson("{\"unrelated\": 123}").isFailure)
    }

    @Test
    fun `remoteServerCacheStore persists large catalogs without size limit`() {
        val tempDir = kotlin.io.path.createTempDirectory("rubooks_srv_cache").toFile()
        try {
            val store = RemoteServerCacheStore(tempDir)
            val hugeList = (1..2500).map { i ->
                RemoteServerBook(
                    name = "Автор $i - Большая книга $i",
                    relativePath = "books/author_$i/book_$i",
                    isDirectory = true,
                    totalSizeBytes = i * 1024L,
                    files = (1..4).map { ch ->
                        RemoteServerAudioFile(
                            name = "0$ch.mp3",
                            relativePath = "books/author_$i/book_$i/0$ch.mp3",
                            sizeBytes = 256L,
                        )
                    },
                    modifiedAtMs = 1_700_000_000_000L + i,
                    dirModifiedAtMs = 1_700_000_000_000L + i,
                )
            }
            store.save("192.168.0.3|toorent_ready|", hugeList, 123456789L)
            val loaded = store.load("192.168.0.3|toorent_ready|")
            assertNotNull(loaded)
            assertEquals(2500, loaded?.books?.size)
            assertEquals(123456789L, loaded?.cachedAtMs)
            assertEquals("books/author_2500/book_2500", loaded?.books?.last()?.relativePath)

            store.clear("192.168.0.3|toorent_ready|")
            assertNull(store.load("192.168.0.3|toorent_ready|"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `serverDraft parses full UNC paths and verification checks paths independently`() {
        val draft = ServerDraft(
            name = "Работа",
            inboxPath = "\\\\192.168.0.3\\torrent_inbox",
            completedPath = "\\\\192.168.0.3\\toorent_ready\\books",
            username = "user",
            password = "pwd",
        )
        assertTrue(draft.isValid)
        assertTrue(draft.isInboxSyntaxValid)
        assertTrue(draft.isCompletedSyntaxValid)

        val inboxCfg = draft.toSmbConfig()
        assertEquals("192.168.0.3", inboxCfg.host)
        assertEquals("torrent_inbox", inboxCfg.share)
        assertEquals("", inboxCfg.subPath)

        val doneCfg = draft.toCompletedSmbConfig()
        assertNotNull(doneCfg)
        assertEquals("192.168.0.3", doneCfg?.host)
        assertEquals("toorent_ready", doneCfg?.share)
        assertEquals("books", doneCfg?.subPath)

        val profile = draft.toProfile("srv_1")
        val reopened = ServerDraft.fromProfile(profile, "pwd", isActive = true)
        assertEquals("\\\\192.168.0.3\\torrent_inbox", reopened.inboxPath)
        assertEquals("\\\\192.168.0.3\\toorent_ready\\books", reopened.completedPath)

        // Independent path verification: only inbox tested when completed is present => not overall green yet
        val onlyInbox = ServerVerificationState(inboxOk = true, completedOk = null, hasCompletedTarget = true)
        assertNull(onlyInbox.isOverallSuccess)

        // Inbox OK + completed FAILED => overall failed
        val partialFail = ServerVerificationState(inboxOk = true, completedOk = false, hasCompletedTarget = true)
        assertEquals(false, partialFail.isOverallSuccess)

        // Both OK => overall green
        val bothOk = ServerVerificationState(inboxOk = true, completedOk = true, hasCompletedTarget = true)
        assertEquals(true, bothOk.isOverallSuccess)
    }

    @Test
    fun `storageAccessHelper real probe detects writable directory and non-existent file parent`() {
        val tempDir = kotlin.io.path.createTempDirectory("rubooks_write_probe").toFile()
        try {
            assertTrue(com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(tempDir))
            val nested = java.io.File(tempDir, "sub/books")
            assertTrue(com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(nested))
            assertTrue(nested.exists() && nested.listFiles().orEmpty().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `findFolderCover detects named jpgs, nested cover dir, and prioritizes cover jpg`() {
        val tempDir = kotlin.io.path.createTempDirectory("rubooks_cover_scan").toFile()
        try {
            val dummyBytes = ByteArray(1024) { 0x55 }
            val erikDir = java.io.File(tempDir, "4. Эрик").apply { mkdirs() }
            val erikImg = java.io.File(erikDir, "Эрик.jpg").apply { writeBytes(dummyBytes) }
            assertEquals(erikImg.absolutePath, AudioFileFormats.findFolderCover(erikDir)?.absolutePath)

            // Prioritizes cover.jpg over back.png or arbitrary jpg
            val backImg = java.io.File(erikDir, "back.png").apply { writeBytes(dummyBytes) }
            assertEquals(erikImg.absolutePath, AudioFileFormats.findFolderCover(erikDir)?.absolutePath)
            val mainCover = java.io.File(erikDir, "cover.jpg").apply { writeBytes(dummyBytes) }
            assertEquals(mainCover.absolutePath, AudioFileFormats.findFolderCover(erikDir)?.absolutePath)
            assertTrue(backImg.exists())

            // Finds image in depth-1 Artwork/Covers subfolder without audio files
            val subBookDir = java.io.File(tempDir, "5. Книга").apply { mkdirs() }
            val coversSub = java.io.File(subBookDir, "Covers").apply { mkdirs() }
            val subImg = java.io.File(coversSub, "front.png").apply { writeBytes(dummyBytes) }
            assertEquals(subImg.absolutePath, AudioFileFormats.findFolderCover(subBookDir)?.absolutePath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `localBookMatcher finds downloaded book by topicId, tracked path, or exact title`() {
        val cat = com.rubooks.app.data.model.CatalogBook(
            topicId = "12345",
            title = "Пелевин Виктор - Возвращение Синей Бороды",
            author = "Пелевин",
            category = "Фантастика",
            size = "610 MB",
            seeders = 10,
            leechers = 1,
            magnetUrl = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789",
            torrentUrl = null,
            coverUrl = null,
        )
        val byId = com.rubooks.app.data.model.LocalBook(
            id = "12345",
            title = "Возвращение Синей Бороды",
            author = "Пелевин",
            folderPath = "/storage/emulated/0/Audiobooks/12345_book",
            chapters = emptyList(),
        )
        val byTitle = com.rubooks.app.data.model.LocalBook(
            id = "/storage/emulated/0/Audiobooks/Other",
            title = "пелевин виктор - возвращение синей бороды",
            author = "Пелевин",
            folderPath = "/storage/emulated/0/Audiobooks/Other",
            chapters = emptyList(),
        )

        assertEquals(byId, com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(cat, listOf(byTitle, byId)))
        assertEquals(byTitle, com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(cat, listOf(byTitle)))
        assertNull(com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(cat, emptyList()))
    }

    @Test
    fun `remoteLibraryDraft validates UNC path and converts to SmbWatchConfig and profile`() {
        val invalid = com.rubooks.app.data.settings.RemoteLibraryDraft(
            name = "Архив",
            uncPath = "not_a_unc_path",
        )
        assertFalse(invalid.isUncSyntaxValid)
        assertFalse(invalid.isValid)
        assertNull(invalid.toSmbConfig())

        val valid = com.rubooks.app.data.settings.RemoteLibraryDraft(
            name = "  Архив NAS ",
            uncPath = "//192.168.1.50/Audiobooks/Fantasy",
            username = "reader",
            password = "pw",
            enabled = true,
        )
        assertTrue(valid.isUncSyntaxValid)
        assertTrue(valid.isValid)
        val cfg = valid.toSmbConfig()
        assertNotNull(cfg)
        assertEquals("192.168.1.50", cfg!!.host)
        assertEquals("Audiobooks", cfg.share)
        assertEquals("Fantasy", cfg.subPath)
        assertEquals("\\\\192.168.1.50\\Audiobooks\\Fantasy", cfg.formattedUncPath())

        val profile = valid.toProfile(resolvedId = "lib_1")
        assertEquals("Архив NAS", profile.name)
        assertTrue(profile.enabled)
        assertEquals("192.168.1.50", profile.displayHost())
    }

    @Test
    fun `smbStreamUri preserves sourceId and RemoteServerBooksHelper copyJobKey and query filter work`() {
        val uri = SmbStreamUri.buildString(
            relativePath = "Fantasy/Book 1/01.mp3",
            fileName = "01.mp3",
            sizeBytes = 42_000L,
            sourceId = "lib_42",
        )
        assertTrue(SmbStreamUri.isSmbUri(uri))
        assertEquals("Fantasy/Book 1/01.mp3", SmbStreamUri.parseRelativePath(uri))
        assertEquals("lib_42", SmbStreamUri.parseSourceId(uri))

        val b1 = RemoteServerBook(
            name = "Война и мир",
            relativePath = "Classic\\Толстой\\Война и мир",
            isDirectory = true,
            totalSizeBytes = 500L,
            files = emptyList(),
            modifiedAtMs = 100L,
            folderLabel = "Classic / Толстой",
            sourceId = "lib_42",
        )
        val b2 = RemoteServerBook(
            name = "Дюна",
            relativePath = "SciFi\\Герберт\\Дюна",
            isDirectory = true,
            totalSizeBytes = 900L,
            files = emptyList(),
            modifiedAtMs = 200L,
            folderLabel = "SciFi / Герберт",
            sourceId = "lib_99",
        )
        assertEquals("lib_42|Classic\\Толстой\\Война и мир", RemoteServerBooksHelper.copyJobKey(b1))
        assertEquals("Дюна", RemoteServerBooksHelper.copyJobKey(b1.copy(relativePath = "Дюна", sourceId = null)))

        val filteredByAuthor = RemoteServerBooksHelper.filterAndSort(
            books = listOf(b1, b2),
            onlyFolders = true,
            sortOrder = ServerBookSortOrder.NAME,
            query = "толст",
        )
        assertEquals(listOf(b1), filteredByAuthor)

        val filteredByFolder = RemoteServerBooksHelper.filterAndSort(
            books = listOf(b1, b2),
            onlyFolders = true,
            sortOrder = ServerBookSortOrder.NAME,
            query = "scifi",
        )
        assertEquals(listOf(b2), filteredByFolder)
    }

    private fun newTestSettingsRepository(): SettingsRepository = SettingsRepository(
        store = InMemoryPreferencesDataStore(),
        secretStore = InMemoryServerSecretStore(),
        defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
        defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
        existingLocalDataChecker = { false },
    )

    @Test
    fun `settings export and import preserves network libraries and passwords`() = runTest {
        val repo1 = newTestSettingsRepository()
        val savedLib = repo1.saveLibraryProfile(
            com.rubooks.app.data.settings.RemoteLibraryDraft(
                name = "Фантастика",
                uncPath = "\\\\192.168.1.77\\Books\\SciFi",
                username = "nas",
                password = "secret_lib_password",
                enabled = true,
            ),
        )
        val disabledLib = repo1.saveLibraryProfile(
            com.rubooks.app.data.settings.RemoteLibraryDraft(
                name = "Архив",
                uncPath = "\\\\192.168.1.78\\Archive",
                anonymous = true,
                enabled = false,
            ),
        )

        val json = repo1.exportSettingsToJson(appVersionName = "1.17", appVersionCode = 117)

        val repo2 = newTestSettingsRepository()
        val importRes = repo2.importSettingsFromJson(json)
        assertTrue(importRes.isSuccess)
        val summary = importRes.getOrThrow()
        assertEquals(2, summary.libraryCount)

        val restored = repo2.getSnapshot()
        assertEquals(2, restored.libraryServers.size)
        assertEquals(listOf(savedLib.id), restored.enabledLibraries.map { it.id })
        assertEquals("secret_lib_password", repo2.getLibraryPassword(savedLib.id))
        assertTrue(restored.libraryServers.any { it.id == disabledLib.id && !it.enabled && it.anonymous })

        val resolvedCfg = repo2.resolveSmbConfigBySourceId(savedLib.id)
        assertNotNull(resolvedCfg)
        assertEquals("192.168.1.77", resolvedCfg!!.host)
        assertEquals("Books", resolvedCfg.share)
        assertEquals("SciFi", resolvedCfg.subPath)
        assertEquals("secret_lib_password", resolvedCfg.password)
    }

    @Test
    fun `catalogRepository builds unicode case-insensitive and yo-aware glob patterns`() {
        val g1 = CatalogRepository.buildCaseInsensitiveGlobPattern("клюквин")
        assertEquals("*[кК][лЛ][юЮ][кК][вВ][иИ][нН]*", g1)
        assertEquals(g1, CatalogRepository.buildCaseInsensitiveGlobPattern("Клюквин"))

        val gYo = CatalogRepository.buildCaseInsensitiveGlobPattern("аксёнов")
        assertEquals(gYo, CatalogRepository.buildCaseInsensitiveGlobPattern("аксенов"))
        assertTrue(gYo.contains("[еёЕЁ]"))

        val gEsc = CatalogRepository.buildCaseInsensitiveGlobPattern("a*b?[c]")
        assertEquals("*[aA][*][bB][?][[][cC]?*", gEsc)
    }
}
