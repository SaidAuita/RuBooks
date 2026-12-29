package com.rubooks.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.DescriptionSpanStyle
import com.rubooks.app.data.catalog.RichDescriptionParser
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.PlaybackProgressMigrationHelper
import com.rubooks.app.data.library.RemoteServerCacheStore
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.model.CatalogBook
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
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.EmptyValueBehavior
import com.rubooks.app.data.torrents.MetadataResolver
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathSanitizer
import com.rubooks.app.data.torrents.PathTemplateEngine
import com.rubooks.app.data.torrents.PathVariable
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
        assertEquals(
            "CAST(c.topic_id AS INTEGER) DESC",
            CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = false, hasDetailsTable = false),
        )
        assertEquals(
            "CAST(c.topic_id AS INTEGER) ASC",
            CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = true, hasDetailsTable = false),
        )
        val recentDesc = CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = false, hasDetailsTable = true)
        assertTrue(recentDesc.contains("d.registered"))
        assertTrue(recentDesc.contains("525600"))
        assertTrue(recentDesc.contains("ASC, CAST(c.topic_id AS INTEGER) DESC"))
        val recentAsc = CatalogRepository.buildOrderSql(SortOrder.RECENT, sortAscending = true, hasDetailsTable = true)
        assertTrue(recentAsc.contains("DESC, CAST(c.topic_id AS INTEGER) ASC"))
        val recentOriginDesc = CatalogRepository.buildOrderSql(
            SortOrder.RECENT,
            sortAscending = false,
            hasDetailsTable = true,
            hasDetailsUpdatedAt = true,
        )
        assertTrue(recentOriginDesc.contains("d.details_updated_at"))
        assertTrue(recentOriginDesc.contains("END DESC, ("))
        assertEquals(
            "c.origin_minutes DESC, CAST(c.topic_id AS INTEGER) DESC",
            CatalogRepository.buildOrderSql(
                SortOrder.RECENT,
                sortAscending = false,
                hasDetailsTable = true,
                hasDetailsUpdatedAt = true,
                hasOriginMinutes = true,
            ),
        )
        val recentIndexedAsc = CatalogRepository.buildOrderSql(
            SortOrder.RECENT,
            sortAscending = true,
            hasDetailsTable = true,
            hasDetailsUpdatedAt = true,
            hasOriginMinutes = true,
        )
        assertTrue(recentIndexedAsc.contains("c.origin_minutes ASC"))
        assertEquals(29_936_633L, CatalogRepository.computeOriginMinutes("33 мин.", 1_796_200_000_000L))
        assertEquals(0L, CatalogRepository.computeOriginMinutes("21-Май-05", 1_796_200_000_000L))
        val perfAsc = CatalogRepository.buildOrderSql(SortOrder.PERFORMER, sortAscending = true)
        assertTrue(perfAsc.contains("COALESCE(d.performer, '') COLLATE NOCASE ASC"))
        assertTrue(perfAsc.contains("CAST(c.topic_id AS INTEGER) DESC"))
    }

    @Test
    fun `formatRegistered adjusts relative torrent age from details_updated_at`() {
        assertEquals(33L, CatalogRepository.parseRegisteredAgeMinutes("33 мин."))
        assertEquals(135L, CatalogRepository.parseRegisteredAgeMinutes("2 часа 15 мин."))
        assertEquals(2L * 1440L + 16L * 60L, CatalogRepository.parseRegisteredAgeMinutes("2 дня 16 часов"))
        assertEquals(5L * 525_600L + 7L * 43_200L, CatalogRepository.parseRegisteredAgeMinutes("5 лет 7 месяцев"))
        assertEquals(null, CatalogRepository.parseRegisteredAgeMinutes("21-Май-05"))

        val parsedMs = 1_796_200_000_000L
        // +9 hours since parse -> 33 min becomes 9 hours 33 min
        assertEquals(
            "9 часов 33 мин.",
            CatalogRepository.formatRegistered("33 мин.", parsedMs, parsedMs + 9L * 60L * 60_000L),
        )
        // Seconds timestamp normalized + 3 days 2 hours since parse
        val parsedSec = parsedMs / 1000L
        assertEquals(
            "3 дня 2 часа",
            CatalogRepository.formatRegistered("33 мин.", parsedSec, parsedMs + (3L * 24L + 1L) * 60L * 60_000L + 30L * 60_000L),
        )
        // Phone clock behind parse time -> keep original value without shrinking
        assertEquals(
            "33 мин.",
            CatalogRepository.formatRegistered("33 мин.", parsedMs, parsedMs - 10L * 60_000L),
        )
        // Explicit date stays expanded rather than rewritten as elapsed duration
        assertEquals(
            "21-Май-2005",
            CatalogRepository.formatRegistered("21-Май-05", parsedMs, parsedMs + 10L * 86_400_000L),
        )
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
    fun `localBookMatcher does not match another narrator or topicId of the same book title`() {
        val catDubrovsky = com.rubooks.app.data.model.CatalogBook(
            topicId = "2637286",
            title = "Толстая Татьяна - Кысь",
            author = "Толстая Татьяна",
            category = "Российская фантастика",
            size = "512 MB",
            seeders = 19,
            leechers = 0,
            magnetUrl = "magnet:?xt=urn:btih:1111111111111111111111111111111111111111",
            torrentUrl = null,
            coverUrl = null,
            performer = "Алексей Дубровский",
        )
        val catRepina = catDubrovsky.copy(
            topicId = "3983640",
            size = "459.7 MB",
            seeders = 13,
            magnetUrl = "magnet:?xt=urn:btih:2222222222222222222222222222222222222222",
            performer = "Репина Светлана",
        )
        val catDubrovskyAltEdition = catDubrovsky.copy(
            topicId = "380944",
            magnetUrl = "magnet:?xt=urn:btih:3333333333333333333333333333333333333333",
        )
        val catSameFirstName = catDubrovsky.copy(
            topicId = "9999999",
            performer = "Алексей Багдасаров",
        )

        val downloadedDubrovsky = com.rubooks.app.data.model.LocalBook(
            id = "2637286",
            title = "Толстая Татьяна - Кысь",
            author = "Толстая Татьяна",
            performer = "Алексей Дубровский",
            folderPath = "/storage/emulated/0/Download/RuBooks/Books/Толстая Татьяна/Кысь [Алексей Дубровский]",
            chapters = emptyList(),
            matchedTopicId = "2637286",
        )

        // Exact downloaded topic matches itself, but never blocks downloading other narrators or editions
        assertEquals(
            downloadedDubrovsky,
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catDubrovsky, listOf(downloadedDubrovsky)),
        )
        assertNull(
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catRepina, listOf(downloadedDubrovsky)),
        )
        assertNull(
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catDubrovskyAltEdition, listOf(downloadedDubrovsky)),
        )

        // Untagged external folder with [Reader] in path matches only that reader
        val untaggedWithBracketReader = com.rubooks.app.data.model.LocalBook(
            id = "/storage/emulated/0/Audiobooks/Толстая Татьяна/Кысь [Алексей Дубровский]",
            title = "Толстая Татьяна - Кысь",
            author = "Толстая Татьяна",
            performer = "",
            folderPath = "/storage/emulated/0/Audiobooks/Толстая Татьяна/Кысь [Алексей Дубровский]",
            chapters = emptyList(),
            matchedTopicId = null,
        )
        assertEquals(
            untaggedWithBracketReader,
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catDubrovsky, listOf(untaggedWithBracketReader)),
        )
        assertNull(
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catRepina, listOf(untaggedWithBracketReader)),
        )
        assertNull(
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catSameFirstName, listOf(untaggedWithBracketReader)),
        )

        // Untagged external folder with unknown narrator must not hijack specific-narrator catalog cards
        val untaggedUnknownReader = com.rubooks.app.data.model.LocalBook(
            id = "/storage/emulated/0/Audiobooks/Толстая Татьяна/Кысь",
            title = "Толстая Татьяна - Кысь",
            author = "Толстая Татьяна",
            performer = "",
            folderPath = "/storage/emulated/0/Audiobooks/Толстая Татьяна/Кысь",
            chapters = emptyList(),
            matchedTopicId = null,
        )
        assertNull(
            com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(catRepina, listOf(untaggedUnknownReader)),
        )
    }

    @Test
    fun `disambiguateExistingDirectoryIfNeeded separates different narrators and editions on disk`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("rubooks_disambig_test").toFile()
        try {
            val authorDir = java.io.File(tempRoot, "Толстая Татьяна").apply { mkdirs() }
            val occupiedBare = java.io.File(authorDir, "Кысь").apply { mkdirs() }
            java.io.File(occupiedBare, "01.mp3").writeBytes(byteArrayOf(1, 2, 3))

            // Same book reuses its own folder
            val sameDir = com.rubooks.app.data.torrents.PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded(
                candidateDir = occupiedBare,
                topicId = "2637286",
                performer = "Алексей Дубровский",
                isSameBookDirectory = { it == occupiedBare },
            )
            assertEquals(occupiedBare.absolutePath, sameDir.absolutePath)

            // Another narrator gets [Репина Светлана]
            val repinaDir = com.rubooks.app.data.torrents.PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded(
                candidateDir = occupiedBare,
                topicId = "3983640",
                performer = "Репина Светлана",
                isSameBookDirectory = { false },
            )
            assertEquals("Кысь [Репина Светлана]", repinaDir.name)

            // Same narrator in a second edition gets [topicId] suffix when [Reader] folder is already occupied
            val occupiedReaderDir = java.io.File(authorDir, "Кысь [Алексей Дубровский]").apply { mkdirs() }
            java.io.File(occupiedReaderDir, "01.mp3").writeBytes(byteArrayOf(4, 5, 6))
            val secondEditionDir = com.rubooks.app.data.torrents.PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded(
                candidateDir = occupiedReaderDir,
                topicId = "380944",
                performer = "Алексей Дубровский",
                isSameBookDirectory = { false },
            )
            assertEquals("Кысь [Алексей Дубровский] [380944]", secondEditionDir.name)
            assertEquals(
                "Алексей Дубровский",
                com.rubooks.app.data.model.LocalBookMatcher.extractReaderHintFromPath(secondEditionDir.absolutePath),
            )
        } finally {
            tempRoot.deleteRecursively()
        }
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

    @Test
    fun `catalogCategoryHelper strips audio tag prefix cleanly`() {
        assertEquals(
            "Российская фантастика",
            com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName("[Аудио] Российская фантастика"),
        )
        assertEquals(
            "Детектив",
            com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName("  [audio]  Детектив  "),
        )
        assertEquals(
            "Классика",
            com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName("Классика"),
        )
    }

    @Test
    fun `remoteFolderBrowser builds nested hierarchy, strips root subPath and builds breadcrumbs`() {
        val books = listOf(
            RemoteServerBook(
                name = "Крылья",
                relativePath = "Audiobook\\Терри Пратчетт\\Номы\\Крылья",
                isDirectory = true,
                totalSizeBytes = 200L,
                files = emptyList(),
                modifiedAtMs = 500L,
            ),
            RemoteServerBook(
                name = "Землекопы",
                relativePath = "Audiobook\\Терри Пратчетт\\Номы\\Землекопы",
                isDirectory = true,
                totalSizeBytes = 300L,
                files = emptyList(),
                modifiedAtMs = 700L,
            ),
            RemoteServerBook(
                name = "Проект «Аве Мария»",
                relativePath = "Audiobook\\Проект «Аве Мария»",
                isDirectory = true,
                totalSizeBytes = 900L,
                files = emptyList(),
                modifiedAtMs = 1000L,
            ),
        )

        val root = com.rubooks.app.data.model.RemoteFolderBrowser.buildLevel(
            books = books,
            rootSubPath = "Audiobook",
            currentPath = "",
            sortOrder = ServerBookSortOrder.RECENT,
        )
        assertTrue(root.breadcrumbs.isEmpty())
        assertEquals(1, root.folders.size)
        assertEquals("Терри Пратчетт", root.folders[0].name)
        assertEquals(2, root.folders[0].bookCount)
        assertEquals(500L, root.folders[0].totalSizeBytes)
        assertEquals(700L, root.folders[0].modifiedAtMs)
        assertEquals(1, root.books.size)
        assertEquals("Проект «Аве Мария»", root.books[0].name)

        val level1 = com.rubooks.app.data.model.RemoteFolderBrowser.buildLevel(
            books = books,
            rootSubPath = "Audiobook",
            currentPath = "Терри Пратчетт",
            sortOrder = ServerBookSortOrder.NAME,
        )
        assertEquals(listOf("Терри Пратчетт" to "Терри Пратчетт"), level1.breadcrumbs)
        assertEquals(1, level1.folders.size)
        assertEquals("Номы", level1.folders[0].name)
        assertTrue(level1.books.isEmpty())

        val level2 = com.rubooks.app.data.model.RemoteFolderBrowser.buildLevel(
            books = books,
            rootSubPath = "Audiobook",
            currentPath = "Терри Пратчетт\\Номы",
            sortOrder = ServerBookSortOrder.NAME,
        )
        assertEquals(
            listOf("Терри Пратчетт" to "Терри Пратчетт", "Номы" to "Терри Пратчетт\\Номы"),
            level2.breadcrumbs,
        )
        assertTrue(level2.folders.isEmpty())
        assertEquals(listOf("Землекопы", "Крылья"), level2.books.map { it.name })
    }

    @Test
    fun `autoSwitchSettings persists in JSON and applyNetworkAutoSwitch toggles server and shelves`() = runTest {
        val repo1 = newTestSettingsRepository()
        val srvHome = repo1.saveServerProfile(
            ServerDraft(name = "Дом", inboxPath = "\\\\192.168.1.30\\inbox", setAsActive = true),
        )
        val srvWork = repo1.saveServerProfile(
            ServerDraft(name = "Работа", inboxPath = "\\\\192.168.0.3\\inbox", setAsActive = false),
        )
        val libHome = repo1.saveLibraryProfile(
            com.rubooks.app.data.settings.RemoteLibraryDraft(
                name = "Полка",
                uncPath = "\\\\192.168.1.30\\install\\Audiobook",
                enabled = true,
            ),
        )
        repo1.setAutoSwitchServersByNetwork(true)
        repo1.applyNetworkAutoSwitch(newActiveServerId = srvWork.id, newEnabledLibraryIds = emptySet())

        val snapAfterWork = repo1.getSnapshot()
        assertTrue(snapAfterWork.autoSwitchServersByNetwork)
        assertEquals(srvWork.id, snapAfterWork.activeServerId)
        assertTrue(snapAfterWork.enabledLibraries.isEmpty())

        val json = repo1.exportSettingsToJson(appVersionName = "1.20", appVersionCode = 120)
        val repo2 = newTestSettingsRepository()
        assertTrue(repo2.importSettingsFromJson(json).isSuccess)
        val restored = repo2.getSnapshot()
        assertTrue(restored.autoSwitchServersByNetwork)
        assertEquals(srvWork.id, restored.activeServerId)
        assertEquals(listOf(srvHome.id, srvWork.id).toSet(), restored.servers.map { it.id }.toSet())
        assertEquals(listOf(libHome.id), restored.libraryServers.map { it.id })
    }

    @Test
    fun `torrentPolicyHelper enforces STOP_AFTER_DOWNLOAD, CHARGING_AND_WIFI, CHARGING_ONLY and ALWAYS`() = runTest {
        val stop = com.rubooks.app.data.model.TorrentSeedingMode.STOP_AFTER_DOWNLOAD
        assertFalse(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(stop, isCharging = false, isWifi = false))
        assertFalse(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(stop, isCharging = true, isWifi = true))

        val chWifi = com.rubooks.app.data.model.TorrentSeedingMode.CHARGING_AND_WIFI
        assertFalse(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(chWifi, isCharging = true, isWifi = false))
        assertFalse(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(chWifi, isCharging = false, isWifi = true))
        assertTrue(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(chWifi, isCharging = true, isWifi = true))

        val chOnly = com.rubooks.app.data.model.TorrentSeedingMode.CHARGING_ONLY
        assertFalse(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(chOnly, isCharging = false, isWifi = true))
        assertTrue(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(chOnly, isCharging = true, isWifi = false))

        val always = com.rubooks.app.data.model.TorrentSeedingMode.ALWAYS
        assertTrue(com.rubooks.app.data.model.TorrentPolicyHelper.isSeedingAllowed(always, isCharging = false, isWifi = false))

        val repo1 = newTestSettingsRepository()
        assertEquals(stop, repo1.getSnapshot().torrentSeedingMode)
        repo1.setTorrentSeedingMode(chWifi)
        val json = repo1.exportSettingsToJson(appVersionName = "1.21", appVersionCode = 121)
        val repo2 = newTestSettingsRepository()
        assertTrue(repo2.importSettingsFromJson(json).isSuccess)
        assertEquals(chWifi, repo2.getSnapshot().torrentSeedingMode)
    }

    @Test
    fun `metadataResolver separates years strictly and cleans author prefix without breaking normal dashes`() {
        val stBook = CatalogBook(
            topicId = "6046488",
            title = "Стругацкий Аркадий, Стругацкий Борис - НИИЧАВО 01, Понедельник начинается в субботу",
            author = "Стругацкие Аркадий и Борис",
            category = "[Аудио] Радиоспектакли и литературные чтения",
            size = "231 МБ",
            seeders = 15,
            leechers = 1,
            magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            torrentUrl = null,
            coverUrl = null,
            performer = "Актерский коллектив",
            series = "НИИЧАВО",
            genres = "Научная фантастика, юмор",
            audioCodec = "MP3",
            registered = "5 лет 7 месяцев",
            releaseYear = "2021",
        )
        val raw = CatalogRawFields(
            topicId = "6046488",
            rawTitle = "Стругацкий Аркадий, Стругацкий Борис - НИИЧАВО 01, Понедельник начинается в субботу [Актерский коллектив, 2021, 192 kbps, MP3]",
            rawDescription = "Понедельник начинается в субботу. Год написания: 1965 Год выпуска : 2021 Автор : Стругацкие Исполнитель : Актерский коллектив Цикл/серия : НИИЧАВО Номер книги : 01 Жанр : Научная фантастика Издательство : Ардис Язык : русский Аудиокодек : MP3",
            registered = "21-Май-21",
            genres = "Научная фантастика, юмор",
            series = "НИИЧАВО",
            performer = "Актерский коллектив",
            audioCodec = "MP3",
        )

        val meta = MetadataResolver.resolve(stBook, rawFields = raw, stripAuthorPrefixFromTitle = true, currentYear = 2026)
        assertEquals("НИИЧАВО 01, Понедельник начинается в субботу", meta.title)
        assertEquals("Научная фантастика", meta.genre)
        assertEquals("1965", meta.yearWritten)
        assertEquals("2021", meta.yearRelease)
        assertEquals("2021", meta.yearTorrent)
        assertEquals("1", meta.sequence)
        assertEquals("Ардис", meta.publisher)
        assertEquals("Русский", meta.language)
        assertEquals("MP3", meta.format)
        assertEquals(BookMediaType.AUDIOBOOK, meta.bookType)

        // Ensure year_written stays empty when only torrent registration & release year exist (never substitutes!)
        val noWrittenDesc = "Год выпуска : 2018 Издательство : Аудиокнига"
        val metaNoWritten = MetadataResolver.resolve(
            stBook.copy(description = noWrittenDesc, registered = "10-Окт-20"),
            rawFields = raw.copy(rawDescription = noWrittenDesc, registered = "10-Окт-20"),
        )
        assertEquals("", metaNoWritten.yearWritten)
        assertEquals("2018", metaNoWritten.yearRelease)
        assertEquals("2020", metaNoWritten.yearTorrent)

        // Real book title with a dash unrelated to author must NOT be chopped
        val dashTitle = MetadataResolver.stripLeadingAuthorPrefix("Москва - Петушки", "Венедикт Ерофеев")
        assertEquals("Москва - Петушки", dashTitle)
    }

    @Test
    fun `pathSanitizer blocks traversal, invalid chars, reserved Windows names and resolves collisions`() {
        assertNotNull(PathSanitizer.validatePatternSecurity("../AudioBooks/{author}/{title}"))
        assertNotNull(PathSanitizer.validatePatternSecurity("/AudioBooks/{title}"))
        assertNotNull(PathSanitizer.validatePatternSecurity("C:\\AudioBooks\\{title}"))
        assertNotNull(PathSanitizer.validatePatternSecurity("AudioBooks/{unknown_var}"))
        assertNotNull(PathSanitizer.validatePatternSecurity("AudioBooks/{title"))
        assertNull(PathSanitizer.validatePatternSecurity("AudioBooks/{author}/{title}"))

        assertEquals("Книга Ч.1 Начало!", PathSanitizer.sanitizeSegment("  Книга: Ч.1 / Начало!?... "))
        assertEquals("_CON", PathSanitizer.sanitizeSegment("CON"))
        assertEquals("", PathSanitizer.sanitizeSegment(".."))

        val collided = PathSanitizer.resolveCollisionIfNeeded(
            segments = listOf("AudioBooks", "Пелевин", "Generation П"),
            existingRelativePaths = setOf("audiobooks/пелевин/generation п"),
            topicId = "12345",
        )
        assertEquals(listOf("AudioBooks", "Пелевин", "Generation П [12345]"), collided)
    }

    @Test
    fun `pathTemplateEngine renders all 9 presets and handles missing fields by policy`() {
        val book = CatalogBook(
            topicId = "555",
            title = "Братья Стругацкие - Пикник на обочине",
            author = "Братья Стругацкие",
            category = "[Аудио] Фантастика",
            size = "300 МБ",
            seeders = 10,
            leechers = 0,
            magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            torrentUrl = null,
            coverUrl = null,
            performer = "Клюквин Александр",
            series = "",
            genres = "Фантастика",
            audioCodec = "MP3",
            registered = "12-Июн-19",
        )
        val meta = MetadataResolver.resolve(book, rawFields = null, stripAuthorPrefixFromTitle = true, currentYear = 2026)

        val genreAuthor = PathTemplateEngine.render(
            pattern = "AudioBooks/{genre}/{author}/{title}",
            metadata = meta,
            windowsLibraryRoot = "D:\\Media",
            synologySharedFolderRoot = "library",
        )
        assertTrue(genreAuthor.isValid)
        assertEquals("AudioBooks/Фантастика/Братья Стругацкие/Пикник на обочине", genreAuthor.relativePath)
        assertEquals("D:\\Media\\AudioBooks\\Фантастика\\Братья Стругацкие\\Пикник на обочине", genreAuthor.windowsFullPath)
        assertEquals("library/AudioBooks/Фантастика/Братья Стругацкие/Пикник на обочине", genreAuthor.synologyDestination)

        // Missing series with SKIP_SEGMENT omits the empty folder instead of putting "Без серии"
        val seriesSkip = PathTemplateEngine.render(
            pattern = "AudioBooks/{author}/{series}/{title}",
            metadata = meta,
            missingPolicy = MissingValuePolicyConfig(emptyBehavior = EmptyValueBehavior.SKIP_SEGMENT),
        )
        assertEquals("AudioBooks/Братья Стругацкие/Пикник на обочине", seriesSkip.relativePath)
        assertTrue(PathVariable.SERIES in seriesSkip.missingVariables)

        // Missing series with USE_FALLBACK fills default value
        val seriesFallback = PathTemplateEngine.render(
            pattern = "AudioBooks/{author}/{series}/{title}",
            metadata = meta,
            missingPolicy = MissingValuePolicyConfig(emptyBehavior = EmptyValueBehavior.USE_FALLBACK),
        )
        assertEquals("AudioBooks/Братья Стругацкие/Без серии/Пикник на обочине", seriesFallback.relativePath)
        assertTrue(PathVariable.SERIES in seriesFallback.usedFallbackVariables)

        // Optimal built-in presets (server + phone) validate cleanly, without EBooks presets
        assertEquals(2, PathTemplateEngine.BUILTIN_PRESETS.size)
        assertEquals("{author}/{title}", PathTemplateEngine.BUILTIN_PRESETS[0].pattern)
        assertEquals("{author}/{title} [{reader}]", PathTemplateEngine.BUILTIN_PRESETS[1].pattern)
        PathTemplateEngine.BUILTIN_PRESETS.forEach { preset ->
            val res = PathTemplateEngine.render(preset.pattern, meta)
            assertTrue("Preset ${preset.id} failed: ${res.validationError}", res.isValid)
        }
    }

    @Test
    fun `settingsRepository persists DownloadIntegrationMode, custom templates and missing policy safely`() = runTest {
        val repo1 = newTestSettingsRepository()
        // Default must remain legacy SMB Watch Folder
        assertEquals(com.rubooks.app.data.torrents.DownloadIntegrationMode.LEGACY_WATCH_FOLDER, repo1.getSnapshot().integrationMode)

        val custom = repo1.savePathTemplate(
            com.rubooks.app.data.torrents.PathTemplate(
                id = "",
                name = "Жанр + Серия",
                pattern = "AudioBooks/{genre}/{series}/{title}",
            ),
        )
        repo1.setDefaultAudioTemplateId(custom.id)
        repo1.setMissingValuePolicy(
            MissingValuePolicyConfig(
                emptyBehavior = EmptyValueBehavior.USE_FALLBACK,
                stripAuthorPrefixFromTitle = true,
                defaultGenre = "Прочее",
            ),
        )
        repo1.setDownloadIntegrationMode(com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT)

        val json = repo1.exportSettingsToJson(appVersionName = "1.22", appVersionCode = 122)
        val repo2 = newTestSettingsRepository()
        assertTrue(repo2.importSettingsFromJson(json).isSuccess)
        val restored = repo2.getSnapshot()
        assertEquals(com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT, restored.integrationMode)
        assertEquals(custom.id, restored.defaultAudioTemplateId)
        assertEquals(1, restored.pathTemplates.size)
        assertEquals("AudioBooks/{genre}/{series}/{title}", restored.pathTemplates[0].pattern)
        assertEquals(EmptyValueBehavior.USE_FALLBACK, restored.missingValuePolicy.emptyBehavior)
        assertEquals("Прочее", restored.missingValuePolicy.defaultGenre)
    }

    @Test
    fun `qBittorrentAdapter handles auth, autoTMM=false custom savepath, state polling, files and v5 fallback`() = runTest {
        var addedSavePath = ""
        var addedAutoTmm = ""
        var addedUseDownloadPath = ""
        var addedCategory = ""
        var addedHasTorrentFile = false
        var categoryCreated = ""
        var forceExpiredOnce = false
        var stopEndpointCalled = false
        var startEndpointCalled = false
        val expectedHash = "0123456789abcdef0123456789abcdef01234567"

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val bodyBytes = ex.requestBody.readBytes()
            val bodyStr = String(bodyBytes, Charsets.UTF_8)
            val cookie = ex.requestHeaders.getFirst("Cookie").orEmpty()

            fun reply(code: Int, text: String, headers: Map<String, String> = emptyMap()) {
                val out = text.toByteArray(Charsets.UTF_8)
                headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
                ex.sendResponseHeaders(code, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            when (path) {
                "/api/v2/auth/login" -> {
                    if (bodyStr.contains("username=admin") && bodyStr.contains("password=secret")) {
                        reply(200, "Ok.", mapOf("Set-Cookie" to "QBT_SID_8888=test_sid_999; HttpOnly; path=/"))
                    } else {
                        reply(200, "Fails.")
                    }
                }
                "/api/v2/app/version" -> {
                    if (!cookie.contains("QBT_SID_8888=test_sid_999")) {
                        reply(403, "Forbidden")
                    } else {
                        reply(200, "v5.3.0")
                    }
                }
                "/api/v2/app/webapiVersion" -> reply(200, "2.11.2")
                "/api/v2/torrents/createCategory" -> {
                    categoryCreated = java.net.URLDecoder.decode(
                        Regex("category=([^&]+)").find(bodyStr)?.groupValues?.get(1).orEmpty(),
                        "UTF-8",
                    )
                    reply(200, "")
                }
                "/api/v2/torrents/add" -> {
                    if (!cookie.contains("QBT_SID_8888=test_sid_999")) {
                        reply(403, "Forbidden")
                        return@createContext
                    }
                    // Extract multipart fields cleanly
                    addedSavePath = Regex("name=\"savepath\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    addedAutoTmm = Regex("name=\"autoTMM\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    addedUseDownloadPath = Regex("name=\"useDownloadPath\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    addedCategory = Regex("name=\"category\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    addedHasTorrentFile = bodyStr.contains("name=\"torrents\"")
                    reply(200, "Ok.")
                }
                "/api/v2/torrents/info" -> {
                    if (!forceExpiredOnce) {
                        forceExpiredOnce = true
                        reply(403, "Expired")
                        return@createContext
                    }
                    if (!cookie.contains("QBT_SID_8888=test_sid_999")) {
                        reply(403, "Forbidden")
                        return@createContext
                    }
                    val respJson = if (addedHasTorrentFile) {
                        """[{"hash":"$expectedHash","name":"Пикник на обочине","save_path":"${addedSavePath.replace("\\", "\\\\")}","content_path":"D:\\\\Books\\\\Пикник","state":"stalledUP","progress":1.0,"total_size":1048576,"downloaded":1048576,"dlspeed":0,"upspeed":15360,"num_seeds":5,"num_leechs":1,"added_on":1700000000,"completion_on":1700000500}]"""
                    } else {
                        "[]"
                    }
                    reply(200, respJson)
                }
                "/api/v2/torrents/files" -> {
                    reply(200, """[{"index":0,"name":"01.mp3","size":524288,"progress":1.0},{"index":1,"name":"02.mp3","size":524288,"progress":1.0}]""")
                }
                "/api/v2/torrents/pause" -> reply(404, "Not Found")
                "/api/v2/torrents/stop" -> {
                    stopEndpointCalled = true
                    reply(200, "")
                }
                "/api/v2/torrents/resume" -> reply(404, "Not Found")
                "/api/v2/torrents/start" -> {
                    startEndpointCalled = true
                    reply(200, "")
                }
                else -> reply(404, "Unknown")
            }
        }
        server.start()
        try {
            val port = server.address.port
            val adapter = com.rubooks.app.data.torrents.QBittorrentAdapter()
            val profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "tsm_work",
                name = "Работа",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
                host = "127.0.0.1",
                port = port,
                username = "admin",
                libraryRootPath = "D:\\AudioBooks",
                category = "RuBooks",
            )

            val diag = adapter.testConnection(profile, "secret").getOrThrow()
            assertTrue(diag.ok)
            assertEquals("v5.3.0", diag.clientVersion)
            assertEquals("2.11.2", diag.apiVersion)

            val receipt = adapter.addTorrent(
                com.rubooks.app.data.torrents.AddTorrentRequest(
                    profile = profile,
                    apiPassword = "secret",
                    magnetUrl = null,
                    torrentBytes = "d8:announce15:http://test/annoee".toByteArray(),
                    torrentFileName = "book.torrent",
                    infoHashHint = expectedHash,
                    targetSavePath = "D:\\AudioBooks\\Фантастика\\Стругацкие\\Пикник",
                    category = "RuBooks",
                ),
            ).getOrThrow()

            assertEquals("RuBooks", categoryCreated)
            assertEquals("D:\\AudioBooks\\Фантастика\\Стругацкие\\Пикник", addedSavePath)
            assertEquals("false", addedAutoTmm)
            assertEquals("false", addedUseDownloadPath)
            assertEquals("RuBooks", addedCategory)
            assertTrue(receipt.verifiedByClient)
            assertEquals(expectedHash, receipt.infoHash)

            val tasks = adapter.listTasks(profile, "secret", setOf(expectedHash)).getOrThrow()
            assertEquals(1, tasks.size)
            assertEquals(com.rubooks.app.data.torrents.ManagedTaskStatus.SEEDING, tasks[0].status)
            assertEquals(15360L, tasks[0].uploadSpeedBps)

            val files = adapter.getTaskFiles(profile, "secret", expectedHash).getOrThrow()
            assertEquals(2, files.size)
            assertEquals("01.mp3", files[0].name)

            adapter.pauseTask(profile, "secret", expectedHash).getOrThrow()
            adapter.resumeTask(profile, "secret", expectedHash).getOrThrow()
            assertTrue(stopEndpointCalled)
            assertTrue(startEndpointCalled)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `managedServerProfiles persist isolated credentials and survive JSON export import`() = runTest {
        val repo1 = newTestSettingsRepository()
        val work = repo1.saveManagedServer(
            profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "",
                name = "Работа",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
                host = "192.168.0.10",
                port = 8080,
                username = "qbit",
                libraryRootPath = "D:\\Media",
                smbShareUnc = "\\\\192.168.0.10\\Media",
                smbUsername = "smb_user",
            ),
            apiPassword = "api_secret_work",
            smbPassword = "smb_secret_work",
            setAsActive = true,
        )

        // Legacy Watch Folder profiles remain untouched
        assertTrue(repo1.getSnapshot().servers.isEmpty())
        assertEquals(com.rubooks.app.data.torrents.DownloadIntegrationMode.LEGACY_WATCH_FOLDER, repo1.getSnapshot().integrationMode)
        assertEquals("api_secret_work", repo1.getManagedServerApiPassword(work.id))
        assertEquals("smb_secret_work", repo1.getManagedServerSmbPassword(work.id))

        val json = repo1.exportSettingsToJson("1.22", 122)
        val repo2 = newTestSettingsRepository()
        assertTrue(repo2.importSettingsFromJson(json).isSuccess)
        val snap2 = repo2.getSnapshot()
        assertEquals(1, snap2.managedServers.size)
        assertEquals(work.id, snap2.activeManagedServer?.id)
        assertEquals("api_secret_work", repo2.getManagedServerApiPassword(work.id))
        assertEquals("smb_secret_work", repo2.getManagedServerSmbPassword(work.id))
    }

    @Test
    fun `synologyDownloadStationAdapter discovers APIs, creates folders, uploads torrent with custom destination and tracks seeding`() = runTest {
        var sawSynoToken = false
        var createdFolderPath = ""
        var createdFolderName = ""
        var createdForceParent = ""
        var ds2Dest = ""
        var ds2Size = ""
        var ds2Type = ""
        var ds2HasTorrent = false
        var pausedId = ""
        var taskCreated = false
        var simulatedExpiredOnce = false
        val expectedHash = "abcdef0123456789abcdef0123456789abcdef01"

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty()
            val bodyBytes = ex.requestBody.readBytes()
            val bodyStr = String(bodyBytes, Charsets.UTF_8)
            val tokenHdr = ex.requestHeaders.getFirst("X-SYNO-TOKEN").orEmpty()
            if (tokenHdr == "syno_csrf_tok") sawSynoToken = true

            fun replyJson(json: String) {
                val out = json.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            when {
                path == "/webapi/query.cgi" -> {
                    replyJson(
                        """{"success":true,"data":{"SYNO.API.Auth":{"minVersion":1,"maxVersion":7,"path":"entry.cgi"},"SYNO.DownloadStation.Task":{"minVersion":1,"maxVersion":3,"path":"DownloadStation/task.cgi"},"SYNO.DownloadStation2.Task":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"},"SYNO.FileStation.CreateFolder":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"},"SYNO.FileStation.List":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"}}}""",
                    )
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("api=SYNO.API.Auth") -> {
                    replyJson("""{"success":true,"data":{"sid":"syno_sid_777","synotoken":"syno_csrf_tok"}}""")
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("api=SYNO.FileStation.CreateFolder") -> {
                    createdFolderPath = java.net.URLDecoder.decode(Regex("folder_path=([^&]+)").find(bodyStr)?.groupValues?.get(1).orEmpty(), "UTF-8")
                    createdFolderName = java.net.URLDecoder.decode(Regex("name=([^&]+)").find(bodyStr)?.groupValues?.get(1).orEmpty(), "UTF-8")
                    createdForceParent = Regex("force_parent=([^&]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    replyJson("""{"success":true,"data":{"folders":[{"name":"Пикник"}]}}""")
                }
                path == "/webapi/entry.cgi" && query.contains("api=SYNO.FileStation.List") -> {
                    replyJson("""{"success":true,"data":{"files":[]}}""")
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("SYNO.DownloadStation2.Task") -> {
                    ds2Dest = Regex("name=\"destination\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    ds2Size = Regex("name=\"size\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    ds2Type = Regex("name=\"type\"\\r?\\n\\r?\\n([^\\r\\n]+)").find(bodyStr)?.groupValues?.get(1).orEmpty()
                    ds2HasTorrent = bodyStr.contains("name=\"torrent\"")
                    taskCreated = true
                    replyJson("""{"success":true,"data":{}}""")
                }
                path == "/webapi/DownloadStation/task.cgi" && query.contains("method=list") -> {
                    if (!simulatedExpiredOnce) {
                        simulatedExpiredOnce = true
                        replyJson("""{"success":false,"error":{"code":105}}""")
                        return@createContext
                    }
                    if (!taskCreated) {
                        replyJson("""{"success":true,"data":{"tasks":[]}}""")
                    } else {
                        val plainDest = ds2Dest.trim('"')
                        replyJson(
                            """{"success":true,"data":{"tasks":[{"id":"dbid_42","title":"Пикник на обочине","size":"204800","status":"seeding","additional":{"detail":{"uri":"magnet:?xt=urn:btih:$expectedHash","destination":"$plainDest","create_time":1700000100,"completed_time":1700000600,"connected_seeders":4,"total_peers":9},"transfer":{"size_downloaded":"204800","speed_download":0,"speed_upload":"8192"}}}]}}""",
                        )
                    }
                }
                path == "/webapi/DownloadStation/task.cgi" && query.contains("method=getinfo") -> {
                    replyJson(
                        """{"success":true,"data":{"tasks":[{"id":"dbid_42","title":"Пикник на обочине","size":"204800","status":"seeding","additional":{"file":[{"id":0,"filename":"01_Введение.mp3","size":204800,"size_downloaded":204800}]}}]}}""",
                    )
                }
                path == "/webapi/DownloadStation/task.cgi" && query.contains("method=pause") -> {
                    pausedId = java.net.URLDecoder.decode(Regex("id=([^&]+)").find(query)?.groupValues?.get(1).orEmpty(), "UTF-8")
                    replyJson("""{"success":true}""")
                }
                else -> replyJson("""{"success":false,"error":{"code":101}}""")
            }
        }
        server.start()
        try {
            val port = server.address.port
            val adapter = com.rubooks.app.data.torrents.SynologyDownloadStationAdapter()
            val profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "tsm_home",
                name = "Дом",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                host = "127.0.0.1",
                port = port,
                username = "nas_user",
                libraryRootPath = "books",
                sendAsTorrentFile = true,
            )

            val diag = adapter.testConnection(profile, "nas_pass").getOrThrow()
            assertTrue(diag.ok)
            assertTrue(diag.apiVersion.contains("DS2"))
            assertTrue(sawSynoToken)

            val fakeTorrent = "d8:announce15:http://test/annoee".toByteArray()
            val receipt = adapter.addTorrent(
                com.rubooks.app.data.torrents.AddTorrentRequest(
                    profile = profile,
                    apiPassword = "nas_pass",
                    magnetUrl = "magnet:?xt=urn:btih:$expectedHash",
                    torrentBytes = fakeTorrent,
                    torrentFileName = "book.torrent",
                    infoHashHint = expectedHash,
                    targetSavePath = "books/AudioBooks/Фантастика/Стругацкие/Пикник",
                ),
            ).getOrThrow()

            assertEquals("[\"/books/AudioBooks/Фантастика/Стругацкие\"]", createdFolderPath)
            assertEquals("[\"Пикник\"]", createdFolderName)
            assertEquals("true", createdForceParent)
            assertEquals("\"books/AudioBooks/Фантастика/Стругацкие/Пикник\"", ds2Dest)
            assertEquals(fakeTorrent.size.toString(), ds2Size)
            assertEquals("\"file\"", ds2Type)
            assertTrue(ds2HasTorrent)

            assertTrue(receipt.verifiedByClient)
            assertEquals("dbid_42", receipt.remoteTaskId)
            assertEquals(expectedHash, receipt.infoHash)

            val tasks = adapter.listTasks(profile, "nas_pass", setOf(expectedHash)).getOrThrow()
            assertEquals(1, tasks.size)
            assertEquals(com.rubooks.app.data.torrents.ManagedTaskStatus.SEEDING, tasks[0].status)
            assertEquals(8192L, tasks[0].uploadSpeedBps)

            val files = adapter.getTaskFiles(profile, "nas_pass", "dbid_42").getOrThrow()
            assertEquals(1, files.size)
            assertEquals("01_Введение.mp3", files[0].name)

            adapter.pauseTask(profile, "nas_pass", "dbid_42").getOrThrow()
            assertEquals("dbid_42", pausedId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `computeSmbBookRelativePath strips libraryRootPath without doubling torrent root folder`() {
        val winProfile = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "srv_win",
            name = "Работа",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
            host = "192.168.0.3",
            libraryRootPath = "D:\\AudioBooks",
        )
        assertEquals(
            "Фантастика\\Стругацкие\\Пикник",
            com.rubooks.app.data.torrents.TorrentStorageManager.computeSmbBookRelativePath(
                profile = winProfile,
                targetSavePath = "D:\\AudioBooks\\Фантастика\\Стругацкие\\Пикник",
                contentPath = "D:\\AudioBooks\\Фантастика\\Стругацкие\\Пикник\\Пикник [MP3]",
                renderedRelative = "AudioBooks/Фантастика/Стругацкие/Пикник",
            ),
        )

        val synoProfile = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "srv_syno",
            name = "Дом",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
            host = "192.168.1.30",
            libraryRootPath = "books",
        )
        assertEquals(
            "AudioBooks\\Фантастика\\Пикник",
            com.rubooks.app.data.torrents.TorrentStorageManager.computeSmbBookRelativePath(
                profile = synoProfile,
                targetSavePath = "books/AudioBooks/Фантастика/Пикник",
                contentPath = "",
                renderedRelative = "AudioBooks/Фантастика/Пикник",
            ),
        )
    }

    @Test
    fun `integrationMode defaults to legacy Watch Folder and supports non-destructive rollback`() = runTest {
        val repo = newTestSettingsRepository()
        assertEquals(
            com.rubooks.app.data.torrents.DownloadIntegrationMode.LEGACY_WATCH_FOLDER,
            repo.getSnapshot().integrationMode,
        )

        repo.saveManagedServer(
            profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "srv_1",
                name = "qBittorrent",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
                host = "192.168.0.3",
                port = 8888,
            ),
            apiPassword = "secret",
            smbPassword = "",
            setAsActive = true,
        )
        repo.setDownloadIntegrationMode(com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT)
        assertEquals(
            com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT,
            repo.getSnapshot().integrationMode,
        )

        // One-tap rollback back to legacy Watch Folder preserves configured servers and credentials
        repo.setDownloadIntegrationMode(com.rubooks.app.data.torrents.DownloadIntegrationMode.LEGACY_WATCH_FOLDER)
        val rolledBack = repo.getSnapshot()
        assertEquals(
            com.rubooks.app.data.torrents.DownloadIntegrationMode.LEGACY_WATCH_FOLDER,
            rolledBack.integrationMode,
        )
        assertEquals(1, rolledBack.managedServers.size)
        assertEquals("secret", repo.getManagedServerApiPassword("srv_1"))
    }

    @Test
    fun `shipped example settings JSON imports cleanly without errors`() = runTest {
        val candidates = listOf(
            java.io.File("docs/examples/rubooks-settings.example.json"),
            java.io.File("../docs/examples/rubooks-settings.example.json"),
        )
        val exampleFile = candidates.firstOrNull { it.exists() }
            ?: error("Example settings file not found from cwd=${java.io.File(".").absolutePath}")
        val rawJson = exampleFile.readText(Charsets.UTF_8)

        val repo = newTestSettingsRepository()
        val summary = repo.importSettingsFromJson(rawJson).getOrThrow()
        val snap = repo.getSnapshot()

        assertEquals(2, summary.serverCount)
        assertEquals(2, summary.libraryCount)
        assertEquals(com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT, snap.integrationMode)
        assertEquals("preset_author", snap.defaultAudioTemplateId)
        assertEquals(1, snap.pathTemplates.size)
        assertEquals("{author}/{title}", snap.pathTemplates[0].pattern)
        assertEquals(2, snap.managedServers.size)
        assertEquals("tsm_work_qbit", snap.activeManagedServerId)
    }

    @Test
    fun `bookFolderMatcher matches SMB folder hierarchy against catalog title and author for on-the-fly cover fallback`() {
        val scoreExact = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Булгаков Михаил - Мастер и Маргарита",
            bookAuthor = "Михаил Булгаков",
            folderName = "М. Булгаков Мастер и Маргарита",
            fullHint = "Михаил Булгаков\\Мастер и Маргарита\\М. Булгаков Мастер и Маргарита",
        )
        assertTrue("Expected high score for Bulgakov folder, got $scoreExact", scoreExact >= 0.75)

        val scoreMismatch = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Булгаков Михаил - Мастер и Маргарита",
            bookAuthor = "Михаил Булгаков",
            folderName = "Лагин Лазарь - Старик Хоттабыч",
            fullHint = "Лагин Лазарь - Старик Хоттабыч",
        )
        assertEquals(0.0, scoreMismatch, 0.001)

        val scorePerformerTag = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Крауч Блейк - Город в Нигде (Сосны-1) [Олег Булдаков, 2024]",
            bookAuthor = "Блейк Крауч",
            folderName = "Крауч Блейк – Город в Нигде [Олег Булдаков]",
            fullHint = "Крауч Блейк\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
        )
        assertTrue("Expected high score for Crouch folder, got $scorePerformerTag", scorePerformerTag >= 0.70)

        val scorePratchettSeries = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Пратчетт Терри - Плоский мир. Вне цикла -, Пирамиды",
            bookAuthor = "Пратчетт",
            folderName = "Терри Пратчетт. Пирамиды",
            fullHint = "Терри Пратчетт. Пирамиды",
        )
        assertTrue("Expected high score for Pratchett Pyramids, got $scorePratchettSeries", scorePratchettSeries >= 0.70)
    }

    @Test
    fun `coversQualityPreset selects standard or hiRes release asset cleanly`() {
        val releaseWithoutHiRes = com.rubooks.app.data.model.RemoteCatalogReleaseInfo(
            tagName = "v1.23",
            catalogUrl = "https://example.org/rubooks_catalog.db",
            catalogSizeBytes = 500_000_000L,
            coversUrl = "https://example.org/covers.db",
            coversSizeBytes = 313_122_816L,
        )
        assertEquals(
            "https://example.org/covers.db" to 313_122_816L,
            releaseWithoutHiRes.coversAssetFor(com.rubooks.app.data.model.CoversQualityPreset.STANDARD),
        )
        assertNull(releaseWithoutHiRes.coversAssetFor(com.rubooks.app.data.model.CoversQualityPreset.HIGH_RES))

        val releaseWithHiRes = releaseWithoutHiRes.copy(
            hiResCoversUrl = "https://example.org/covers_400q25.db",
            hiResCoversSizeBytes = 862_814_208L,
        )
        assertEquals(
            "https://example.org/covers_400q25.db" to 862_814_208L,
            releaseWithHiRes.coversAssetFor(com.rubooks.app.data.model.CoversQualityPreset.HIGH_RES),
        )
        assertEquals(
            com.rubooks.app.data.model.CoversQualityPreset.STANDARD,
            com.rubooks.app.data.model.CoversQualityPreset.fromId("unknown_id"),
        )
        assertEquals(
            com.rubooks.app.data.model.CoversQualityPreset.HIGH_RES,
            com.rubooks.app.data.model.CoversQualityPreset.fromId("hires"),
        )
    }

    @Test
    fun `extractPrimaryAuthorQuery cleans initials and co-authors cleanly`() {
        assertEquals(
            "Булгаков",
            com.rubooks.app.ui.MainViewModel.extractPrimaryAuthorQuery("М.А. Булгаков"),
        )
        assertEquals(
            "Терри Пратчетт",
            com.rubooks.app.ui.MainViewModel.extractPrimaryAuthorQuery("Терри Пратчетт"),
        )
        assertEquals(
            "Гейман Нил",
            com.rubooks.app.ui.MainViewModel.extractPrimaryAuthorQuery("Гейман Нил, Пратчетт Терри"),
        )
    }

    @Test
    fun `localFolderBrowser builds nested folders and collapses single-child branches`() {
        val sample = listOf(
            com.rubooks.app.data.model.LocalBook(
                id = "1",
                title = "Вещие сестрички",
                author = "Терри Пратчетт",
                folderPath = "/storage/emulated/0/Audiobooks/ВЕДЬМЫ/Вещие сестрички",
                chapters = emptyList(),
                updatedAtMs = 100L,
            ),
            com.rubooks.app.data.model.LocalBook(
                id = "2",
                title = "Собачье сердце",
                author = "Михаил Булгаков",
                folderPath = "/storage/emulated/0/Audiobooks/6657612_Собачье_сердце",
                chapters = emptyList(),
                updatedAtMs = 200L,
            ),
            com.rubooks.app.data.model.LocalBook(
                id = "3",
                title = "Бег",
                author = "Михаил Булгаков",
                folderPath = "/storage/emulated/0/Download/RuBooks/Books/6640137_Бег",
                chapters = emptyList(),
                updatedAtMs = 300L,
            ),
        )
        val root = com.rubooks.app.data.model.LocalFolderBrowser.buildLevel(sample, "")
        assertEquals(2, root.folders.size)
        assertEquals("Audiobooks", root.folders[0].name)
        assertEquals(2, root.folders[0].bookCount)
        assertEquals("Download/RuBooks/Books", root.folders[1].name)
        assertEquals(1, root.folders[1].bookCount)

        val audiobooks = com.rubooks.app.data.model.LocalFolderBrowser.buildLevel(sample, "Audiobooks")
        assertEquals(1, audiobooks.folders.size)
        assertEquals("ВЕДЬМЫ", audiobooks.folders[0].name)
        assertEquals(1, audiobooks.books.size)
        assertEquals("Собачье сердце", audiobooks.books[0].title)
    }

    @Test
    fun `phoneBookPathHelper formats author and title with reader and drops empty reader brackets`() {
        val book = CatalogBook(
            topicId = "6657612",
            title = "Булгаков Михаил - Собачье сердце (Александр Клюквин)",
            author = "Булгаков Михаил",
            category = "[Аудио] Классика",
            size = "523 МБ",
            seeders = 10,
            leechers = 0,
            magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            torrentUrl = null,
            coverUrl = null,
            performer = "Александр Клюквин",
            series = "",
            genres = "Классика",
            audioCodec = "MP3",
            registered = "01-Дек-2026",
        )
        val segs = com.rubooks.app.data.torrents.PhoneBookPathHelper.resolveSegments(
            phoneTemplateId = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            customTemplates = emptyList(),
            missingPolicy = MissingValuePolicyConfig(),
            catalogBook = book,
        )
        assertEquals(listOf("Булгаков Михаил", "Собачье сердце [Александр Клюквин]"), segs)

        val noReaderBook = book.copy(title = "Беляев Александр - Ариэль", author = "Беляев Александр", performer = "")
        val segsNoReader = com.rubooks.app.data.torrents.PhoneBookPathHelper.resolveSegments(
            phoneTemplateId = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            customTemplates = emptyList(),
            missingPolicy = MissingValuePolicyConfig(),
            catalogBook = noReaderBook,
        )
        assertEquals(listOf("Беляев Александр", "Ариэль"), segsNoReader)

        val fallbackSegs = com.rubooks.app.data.torrents.PhoneBookPathHelper.resolveSegments(
            phoneTemplateId = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            customTemplates = emptyList(),
            missingPolicy = MissingValuePolicyConfig(),
            fallbackTitle = "Александр Беляев - Человек, потерявший лицо [Денис Офицеров]",
        )
        assertEquals(listOf("Александр Беляев", "Человек, потерявший лицо [Денис Офицеров]"), fallbackSegs)
    }

    @Test
    fun `smbWatchClient unwraps single nested wrapper folder while preserving disc subfolders`() {
        val wrapped = listOf(
            "Михаил Булгаков - Собачье сердце (Александр Клюквин)/001.mp3",
            "Михаил Булгаков - Собачье сердце (Александр Клюквин)/002.mp3",
        )
        assertEquals(
            listOf("001.mp3", "002.mp3"),
            com.rubooks.app.data.torrent.SmbWatchClient.unwrapRedundantWrapperFolders(wrapped),
        )

        val wrappedMultiDisc = listOf(
            "BookFolder/CD1/01.mp3",
            "BookFolder/CD2/01.mp3",
        )
        assertEquals(
            listOf("CD1/01.mp3", "CD2/01.mp3"),
            com.rubooks.app.data.torrent.SmbWatchClient.unwrapRedundantWrapperFolders(wrappedMultiDisc),
        )

        val singleDiscDirect = listOf("CD1/01.mp3", "CD1/02.mp3")
        assertEquals(
            singleDiscDirect,
            com.rubooks.app.data.torrent.SmbWatchClient.unwrapRedundantWrapperFolders(singleDiscDirect),
        )
    }

    @Test
    fun `settingsRepository persists and exports phoneAudioTemplateId with author-title-reader default`() = runTest {
        val repo1 = newTestSettingsRepository()
        assertEquals(
            PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            repo1.getSnapshot().phoneAudioTemplateId,
        )
        repo1.setPhoneAudioTemplateId(PathTemplateEngine.PRESET_AUTHOR_ID)
        assertEquals(PathTemplateEngine.PRESET_AUTHOR_ID, repo1.getSnapshot().phoneAudioTemplateId)

        val jsonStr = repo1.exportSettingsToJson("1.24", 124)
        val repo2 = newTestSettingsRepository()
        val importRes = repo2.importSettingsFromJson(jsonStr)
        assertTrue(importRes.isSuccess)
        assertEquals(PathTemplateEngine.PRESET_AUTHOR_ID, repo2.getSnapshot().phoneAudioTemplateId)
    }

    @Test
    fun `bookFolderMatcher rejects mismatched series volume numbers`() {
        val folder = "Двадцать два несчастья. Книга 5 [Александр Воронов]"
        val hint = "Сугралинов Данияр, Фонд А Двадцать два несчастья. Книга 5 [Александр Воронов]"
        val scoreWrong = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Сугралинов Данияр, Фонд А. - Двадцать два несчастья. Книга 7",
            bookAuthor = "Сугралинов Данияр, Фонд А.",
            folderName = folder,
            fullHint = hint,
        )
        val scoreRight = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
            bookTitle = "Сугралинов Данияр, Фонд А. - Двадцать два несчастья. Книга 5",
            bookAuthor = "Сугралинов Данияр, Фонд А.",
            folderName = folder,
            fullHint = hint,
        )
        assertEquals(0.0, scoreWrong, 0.0001)
        assertTrue("Expected scoreRight >= 0.9 but was $scoreRight", scoreRight >= 0.9)
    }

    @Test
    fun `cleanupCancelledCopy deletes book files and empty author folder while keeping root`() {
        val rootDir = java.nio.file.Files.createTempDirectory("rubooks_cancel_test").toFile()
        try {
            val authorDir = java.io.File(rootDir, "Ветров Клим")
            val bookDir = java.io.File(authorDir, "Девятиэтажники 2 [CHUGA]")
            bookDir.mkdirs()
            val part1 = java.io.File(bookDir, "01.mp3").apply { writeText("audio1") }
            val tmpFile = java.io.File(bookDir, "02.mp3.rubooks.tmp").apply { writeText("partial") }

            com.rubooks.app.data.settings.StorageAccessHelper.cleanupCancelledCopy(
                context = null,
                destDir = bookDir,
                stopAtRoot = rootDir,
                mediaUris = emptyList(),
                createdFiles = listOf(part1),
            )

            assertFalse("Partial mp3 should be deleted", part1.exists())
            assertFalse("Partial tmp should be deleted", tmpFile.exists())
            assertFalse("Book dir should be deleted", bookDir.exists())
            assertFalse("Empty author dir should be deleted", authorDir.exists())
            assertTrue("Root download folder must remain intact", rootDir.exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `managedServerProfile infers Synology host and root from SMB path and syncs watch folder`() = runTest {
        val repo = newTestSettingsRepository()
        val syno = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "",
            name = "Дом",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
            port = 5000,
            username = "said",
            watchFolderUnc = "\\\\192.168.1.30\\torrent_2\\.torrent_inbox",
            smbShareUnc = "\\\\192.168.1.30\\install\\Audiobook",
        )
        assertTrue(syno.isValid)
        val saved = repo.saveManagedServer(syno, apiPassword = "pass", smbPassword = "", setAsActive = true)
        assertEquals("192.168.1.30", saved.host)
        assertEquals("install/Audiobook", saved.libraryRootPath)
        assertEquals("said", saved.smbUsername)
        assertEquals("pass", repo.getManagedServerSmbPassword(saved.id))

        val snap = repo.getSnapshot()
        assertEquals(1, snap.servers.size)
        assertEquals("192.168.1.30", snap.servers[0].host)
        assertEquals("torrent_2", snap.servers[0].share)
        assertEquals(".torrent_inbox", snap.servers[0].inboxSubPath)
        assertEquals("\\\\192.168.1.30\\install\\Audiobook", snap.servers[0].completedPath)
    }

    @Test
    fun `synologyDownloadStationAdapter falls back to magnet when file upload returns 101`() = runTest {
        var sawMagnetUrlFallback = false
        val expectedHash = "fedcba9876543210fedcba9876543210fedcba98"
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val bodyStr = String(ex.requestBody.readBytes(), Charsets.UTF_8)

            fun replyJson(json: String) {
                val out = json.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            when {
                path == "/webapi/query.cgi" -> {
                    replyJson("""{"success":true,"data":{"SYNO.API.Auth":{"minVersion":1,"maxVersion":7,"path":"entry.cgi"},"SYNO.DownloadStation.Task":{"minVersion":1,"maxVersion":3,"path":"DownloadStation/task.cgi"},"SYNO.DownloadStation2.Task":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"}}}""")
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("api=SYNO.API.Auth") -> {
                    replyJson("""{"success":true,"data":{"sid":"syno_sid","synotoken":"tok"}}""")
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("SYNO.DownloadStation2.Task") -> {
                    if (bodyStr.contains("name=\"torrent\"")) {
                        replyJson("""{"success":false,"error":{"code":101}}""")
                    } else {
                        sawMagnetUrlFallback = bodyStr.contains("magnet:?xt=urn:btih:$expectedHash")
                        replyJson("""{"success":true,"data":{}}""")
                    }
                }
                path == "/webapi/DownloadStation/task.cgi" && (bodyStr.contains("method=create") || bodyStr.contains("name=\"file\"")) -> {
                    replyJson("""{"success":false,"error":{"code":101}}""")
                }
                else -> replyJson("""{"success":true,"data":{"tasks":[]}}""")
            }
        }
        server.start()
        try {
            val adapter = com.rubooks.app.data.torrents.SynologyDownloadStationAdapter()
            val profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "tsm_home_fallback",
                name = "Дом",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                host = "127.0.0.1",
                port = server.address.port,
                username = "said",
                libraryRootPath = "install/Audiobook",
                sendAsTorrentFile = true,
            )
            val res = adapter.addTorrent(
                com.rubooks.app.data.torrents.AddTorrentRequest(
                    profile = profile,
                    apiPassword = "pwd",
                    magnetUrl = "magnet:?xt=urn:btih:$expectedHash",
                    torrentBytes = "d8:announce15:http://test/annoee".toByteArray(),
                    infoHashHint = expectedHash,
                    targetSavePath = "install/Audiobook/Диккенс/Рождественская песнь",
                ),
            )
            assertTrue("Expected magnet fallback to succeed: ${res.exceptionOrNull()}", res.isSuccess)
            assertTrue(sawMagnetUrlFallback)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun synologyDownloadStationAdapter_surfacesDuplicateStatusExtra_andLightweightTest() = kotlinx.coroutines.runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var sawDs2ListLimit1 = false
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.query.orEmpty()
            val bodyStr = String(ex.requestBody.readBytes(), Charsets.UTF_8)
            val allParams = "$query&$bodyStr"

            fun replyJson(json: String) {
                val out = json.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            when {
                path == "/webapi/query.cgi" -> {
                    replyJson("""{"success":true,"data":{"SYNO.API.Auth":{"minVersion":1,"maxVersion":7,"path":"entry.cgi"},"SYNO.DownloadStation.Task":{"minVersion":1,"maxVersion":3,"path":"DownloadStation/task.cgi"},"SYNO.DownloadStation2.Task":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"},"SYNO.FileStation.List":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"}}}""")
                }
                path == "/webapi/entry.cgi" && bodyStr.contains("SYNO.API.Auth") -> {
                    replyJson("""{"success":true,"data":{"sid":"syno_sid","synotoken":"tok"}}""")
                }
                path == "/webapi/entry.cgi" && allParams.contains("SYNO.DownloadStation2.Task") && allParams.contains("method=list") -> {
                    sawDs2ListLimit1 = allParams.contains("limit=1")
                    replyJson("""{"success":true,"data":{"total":227,"task":[]}}""")
                }
                path == "/webapi/entry.cgi" && allParams.contains("SYNO.FileStation.List") -> {
                    replyJson("""{"success":true,"data":{"total":1,"files":[]}}""")
                }
                path == "/webapi/DownloadStation/task.cgi" -> {
                    replyJson("""{"success":true,"data":{"tasks":[{"id":"dbid_5413","size":0,"status":"error","status_extra":{"error_detail":"torrent_duplicate"},"title":"5987207","type":"bt","additional":{"detail":{"destination":"install/Audiobook/Диккенс/Книга","uri":"5987207"}}}]}}""")
                }
                else -> replyJson("""{"success":true,"data":{}}""")
            }
        }
        server.start()
        try {
            val adapter = com.rubooks.app.data.torrents.SynologyDownloadStationAdapter()
            val profile = com.rubooks.app.data.torrents.ManagedServerProfile(
                id = "tsm_syno_diag",
                name = "Дом",
                clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                host = "127.0.0.1",
                port = server.address.port,
                username = "said",
                libraryRootPath = "install/Audiobook",
            )
            val diag = adapter.testConnection(profile, "pwd").getOrThrow()
            assertTrue(sawDs2ListLimit1)
            assertTrue(diag.message.contains("227"))

            val tasks = adapter.listTasks(profile, "pwd", setOf("dbid_5413")).getOrThrow()
            assertEquals(1, tasks.size)
            assertEquals(com.rubooks.app.data.torrents.ManagedTaskStatus.ERROR, tasks[0].status)
            assertTrue(tasks[0].errorMessage?.contains("дубликат") == true)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun smbWatchClient_resolveHostAddress_returnsLiteralImmediatelyAndBoundsUnknownHost() {
        assertEquals("192.168.1.30", SmbWatchClient.resolveHostAddress("192.168.1.30"))
        SmbWatchClient.clearNegativeHostCache()
        val t0 = System.currentTimeMillis()
        val res = SmbWatchClient.resolveHostAddress("nonexistent-rubooks-host-xyz.invalid", timeoutMs = 400L)
        val dt = System.currentTimeMillis() - t0
        assertEquals("nonexistent-rubooks-host-xyz.invalid", res)
        assertTrue("Expected bounded timeout, took ${dt}ms", dt < 2000L)
    }

    @Test
    fun managedServerProfile_watchFolderDispatchModeValidation_onlyRequiresValidWatchFolderUnc() {
        val watchLoc = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "loc_watch",
            name = "Дом",
            dispatchMode = com.rubooks.app.data.torrents.LocationDispatchMode.WATCH_FOLDER,
            watchFolderUnc = "\\\\192.168.1.30\\torrent_2\\.torrent_inbox",
        )
        assertTrue(watchLoc.isValid)

        val invalidWatch = watchLoc.copy(watchFolderUnc = "")
        assertFalse(invalidWatch.isValid)
    }

    @Test
    fun catalogRepository_buildOrderSql_handlesSizeAndBitrateOrders() {
        val sizeSql = com.rubooks.app.data.catalog.CatalogRepository.buildOrderSql(
            sortOrder = SortOrder.SIZE,
            sortAscending = false,
            hasDetailsTable = true,
        )
        assertTrue(sizeSql.contains("d.size_bytes"))
        assertTrue(sizeSql.contains("1073741824.0"))
        assertTrue(sizeSql.contains("DESC"))

        val brSql = com.rubooks.app.data.catalog.CatalogRepository.buildOrderSql(
            sortOrder = SortOrder.BITRATE,
            sortAscending = false,
            hasDetailsTable = true,
        )
        assertTrue(brSql.contains("BETWEEN 8 AND 1500"))
        assertTrue(brSql.contains("320"))
    }

    @Test
    fun remoteServerBooksHelper_sortAscending_togglesNewestAndOldestFirst() {
        val older = RemoteServerBook(name = "Alpha", relativePath = "Alpha", isDirectory = true, totalSizeBytes = 200L, files = emptyList(), modifiedAtMs = 1_000L)
        val newer = RemoteServerBook(name = "Beta", relativePath = "Beta", isDirectory = true, totalSizeBytes = 100L, files = emptyList(), modifiedAtMs = 2_000L)
        val list = listOf(older, newer)

        val newestFirst = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = false, sortOrder = ServerBookSortOrder.RECENT, sortAscending = false)
        assertEquals(listOf("Beta", "Alpha"), newestFirst.map { it.name })

        val oldestFirst = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = false, sortOrder = ServerBookSortOrder.RECENT, sortAscending = true)
        assertEquals(listOf("Alpha", "Beta"), oldestFirst.map { it.name })

        val sizeAsc = RemoteServerBooksHelper.filterAndSort(list, onlyFolders = false, sortOrder = ServerBookSortOrder.SIZE, sortAscending = true)
        assertEquals(listOf("Beta", "Alpha"), sizeAsc.map { it.name })
    }

    @Test
    fun catalogPatchPlanner_selectsMonthlyAndCumulativePatchesCleanly() {
        val manifest = com.rubooks.app.data.model.CatalogPatchManifest(
            baseEpoch = "2026-12",
            patches = listOf(
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-01",
                    kind = "monthly",
                    catalogAsset = "catalog_delta_2027-01.db",
                    coversAsset = "covers_delta_2027-01.db",
                    topicsCount = 120,
                ),
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-02",
                    kind = "monthly",
                    catalogAsset = "catalog_delta_2027-02.db",
                    coversAsset = "covers_delta_2027-02.db",
                    topicsCount = 95,
                ),
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-H1",
                    kind = "cumulative",
                    supersedes = listOf("2027-01", "2027-02"),
                    catalogAsset = "catalog_cumul_2027-H1.db",
                    coversAsset = "covers_cumul_2027-H1.db",
                    topicsCount = 215,
                ),
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-07",
                    kind = "monthly",
                    catalogAsset = "catalog_delta_2027-07.db",
                    topicsCount = 80,
                ),
            ),
        )
        val assets = mapOf(
            "catalog_delta_2027-01.db" to ("https://example.com/c1.db" to 1000L),
            "covers_delta_2027-01.db" to ("https://example.com/v1.db" to 500L),
            "catalog_delta_2027-02.db" to ("https://example.com/c2.db" to 900L),
            "covers_delta_2027-02.db" to ("https://example.com/v2.db" to 400L),
            "catalog_cumul_2027-H1.db" to ("https://example.com/cum.db" to 1800L),
            "covers_cumul_2027-H1.db" to ("https://example.com/vcum.db" to 850L),
            "catalog_delta_2027-07.db" to ("https://example.com/c7.db" to 700L),
        )

        // Fresh user on 2026-12 gets cumulative 2027-H1 (replacing 2027-01 & 2027-02) + 2027-07
        val forFresh = com.rubooks.app.data.model.CatalogPatchPlanner.planPendingPatches(
            manifest = manifest,
            localBaseEpoch = "2026-12",
            appliedPatchIds = emptySet(),
            assetMap = assets,
        )
        assertEquals(listOf("2027-H1", "2027-07"), forFresh.map { it.entry.id })

        // User who already applied 2027-01 and 2027-02 only needs 2027-07 (skips cumulative 2027-H1)
        val forUpToDateH1 = com.rubooks.app.data.model.CatalogPatchPlanner.planPendingPatches(
            manifest = manifest,
            localBaseEpoch = "2026-12",
            appliedPatchIds = setOf("2027-01", "2027-02"),
            assetMap = assets,
        )
        assertEquals(listOf("2027-07"), forUpToDateH1.map { it.entry.id })
    }

    @Test
    fun catalogUpdateScheduleHelper_respectsEnabledFlagAndIntervalThresholds() {
        val now = 2_000_000_000_000L
        assertFalse(
            com.rubooks.app.data.model.CatalogUpdateScheduleHelper.isCheckDue(
                enabled = false,
                interval = com.rubooks.app.data.model.CatalogUpdateInterval.MONTHLY,
                lastCheckedAtMs = 0L,
                nowMs = now,
            ),
        )
        assertTrue(
            com.rubooks.app.data.model.CatalogUpdateScheduleHelper.isCheckDue(
                enabled = true,
                interval = com.rubooks.app.data.model.CatalogUpdateInterval.MONTHLY,
                lastCheckedAtMs = 0L,
                nowMs = now,
            ),
        )
        // Checked 10 days ago with MONTHLY (30 days) -> not due yet
        assertFalse(
            com.rubooks.app.data.model.CatalogUpdateScheduleHelper.isCheckDue(
                enabled = true,
                interval = com.rubooks.app.data.model.CatalogUpdateInterval.MONTHLY,
                lastCheckedAtMs = now - 10L * 86_400_000L,
                nowMs = now,
            ),
        )
        // Checked 10 days ago with WEEKLY (7 days) -> due now
        assertTrue(
            com.rubooks.app.data.model.CatalogUpdateScheduleHelper.isCheckDue(
                enabled = true,
                interval = com.rubooks.app.data.model.CatalogUpdateInterval.WEEKLY,
                lastCheckedAtMs = now - 10L * 86_400_000L,
                nowMs = now,
            ),
        )
    }

    @Test
    fun catalogMirrorMode_parsesAndProvidesFallbackUrls() {
        assertEquals(
            com.rubooks.app.data.model.CatalogMirrorMode.AUTO,
            com.rubooks.app.data.model.CatalogMirrorMode.fromId(null),
        )
        assertEquals(
            com.rubooks.app.data.model.CatalogMirrorMode.HUGGING_FACE_ONLY,
            com.rubooks.app.data.model.CatalogMirrorMode.fromId("huggingface"),
        )
        val rel = com.rubooks.app.data.model.RemoteCatalogReleaseInfo(
            tagName = "BASE",
            catalogUrl = "https://github.com/base/rubooks_catalog.db",
            catalogSizeBytes = 100L,
            coversUrl = "https://github.com/base/covers.db",
            coversSizeBytes = 50L,
            fallbackCatalogUrl = "https://huggingface.co/datasets/SaidAuitaKlg/RuBooks-Catalog/resolve/main/base/rubooks_catalog.db",
            fallbackCoversUrl = "https://huggingface.co/datasets/SaidAuitaKlg/RuBooks-Catalog/resolve/main/base/covers.db",
        )
        assertEquals(
            "https://huggingface.co/datasets/SaidAuitaKlg/RuBooks-Catalog/resolve/main/base/covers.db",
            rel.fallbackCoversUrlFor(com.rubooks.app.data.model.CoversQualityPreset.STANDARD),
        )
    }

    @Test
    fun catalogPatchPlanner_planCoverCatchupPatches_returnsOnlyAppliedCoverPatches() {
        val manifest = com.rubooks.app.data.model.CatalogPatchManifest(
            baseEpoch = "2026-11",
            patches = listOf(
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2026-12",
                    baseEpoch = "2026-11",
                    catalogAsset = "catalog_delta_2026-12.db",
                    coversAsset = "covers_delta_2026-12.db",
                    coversHiResAsset = "covers_400q25_delta_2026-12.db",
                    createdAt = "2026-12-01T12:00:00Z",
                ),
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-01",
                    baseEpoch = "2026-11",
                    catalogAsset = "catalog_delta_2027-01.db",
                    coversAsset = "covers_delta_2027-01.db",
                    coversHiResAsset = "",
                    createdAt = "2027-01-01T12:00:00Z",
                ),
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2027-H1",
                    baseEpoch = "2026-11",
                    kind = "cumulative",
                    catalogAsset = "catalog_cumul_2027-H1.db",
                    coversAsset = "covers_cumul_2027-H1.db",
                    supersedes = listOf("2026-12", "2027-01"),
                    createdAt = "2027-06-30T12:00:00Z",
                ),
            ),
        )
        val assets = mapOf(
            "covers_delta_2026-12.db" to ("https://example.com/cov12.db" to 120L),
            "covers_400q25_delta_2026-12.db" to ("https://example.com/cov12_hi.db" to 280L),
            "covers_delta_2027-01.db" to ("https://example.com/cov01.db" to 90L),
            "covers_cumul_2027-H1.db" to ("https://example.com/covH1.db" to 300L),
        )
        val catchup = com.rubooks.app.data.model.CatalogPatchPlanner.planCoverCatchupPatches(
            manifest = manifest,
            localBaseEpoch = "2026-11",
            appliedPatchIds = setOf("2026-12"),
            assetMap = assets,
        )
        assertEquals(listOf("2026-12"), catchup.map { it.entry.id })
        assertEquals(
            "https://example.com/cov12_hi.db" to 280L,
            catchup.first().coversAssetFor(com.rubooks.app.data.model.CoversQualityPreset.HIGH_RES),
        )

        val catchupCumul = com.rubooks.app.data.model.CatalogPatchPlanner.planCoverCatchupPatches(
            manifest = manifest,
            localBaseEpoch = "2026-11",
            appliedPatchIds = setOf("2026-12", "2027-01", "2027-H1"),
            assetMap = assets,
        )
        assertEquals(listOf("2027-H1"), catchupCumul.map { it.entry.id })
    }

    @Test
    fun catalogBook_topicPageUrl_buildsValidRutrackerTopicUrlForDigitsOnly() {
        val validBook = CatalogBook(
            topicId = "6945949",
            title = "Test",
            author = "Author",
            category = "Cat",
            size = "100 MB",
            seeders = 1,
            leechers = 0,
            magnetUrl = null,
            torrentUrl = null,
            coverUrl = null,
        )
        assertEquals("https://rutracker.org/forum/viewtopic.php?t=6945949", validBook.topicPageUrl)

        val invalidBook = validBook.copy(topicId = "abc")
        assertNull(invalidBook.topicPageUrl)
    }

    @Test
    fun networkCoverFetcher_parsesContentRangeAndDetectsImageMagic() {
        assertEquals(37952, com.rubooks.app.data.catalog.NetworkCoverFetcher.parseContentRangeTotal("bytes 0-10239/37952"))
        assertNull(com.rubooks.app.data.catalog.NetworkCoverFetcher.parseContentRangeTotal("bytes 0-10239/*"))
        assertNull(com.rubooks.app.data.catalog.NetworkCoverFetcher.parseContentRangeTotal(null))

        val jpeg = ByteArray(256).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
        }
        assertEquals("image/jpeg", com.rubooks.app.data.catalog.NetworkCoverFetcher.detectMimeType(jpeg))

        val htmlBytes = ("<html><body><h1>404 Not Found</h1></body></html>" + " ".repeat(120)).encodeToByteArray()
        assertNull(com.rubooks.app.data.catalog.NetworkCoverFetcher.detectMimeType(htmlBytes, "image/jpeg"))
    }

    @Test
    fun catalogPatchPlanner_reappliesSameMonthPatchWhenRemoteTimestampIsNewer() {
        val manifest = com.rubooks.app.data.model.CatalogPatchManifest(
            baseEpoch = "2026-12",
            patches = listOf(
                com.rubooks.app.data.model.CatalogPatchEntry(
                    id = "2026-12",
                    kind = "monthly",
                    baseEpoch = "2026-12",
                    createdAt = "2026-12-02T11:19:34Z",
                    catalogAsset = "catalog_delta_2026-12.db",
                ),
            ),
        )
        val assets = mapOf("catalog_delta_2026-12.db" to ("https://example.com/d.db" to 100L))

        val needsReapply = com.rubooks.app.data.model.CatalogPatchPlanner.planPendingPatches(
            manifest = manifest,
            localBaseEpoch = "2026-12",
            appliedPatchIds = setOf("2026-12"),
            assetMap = assets,
            localBuiltAt = "2026-12-02T05:36:37Z",
        )
        assertEquals(listOf("2026-12"), needsReapply.map { it.entry.id })

        val alreadyUpToDate = com.rubooks.app.data.model.CatalogPatchPlanner.planPendingPatches(
            manifest = manifest,
            localBaseEpoch = "2026-12",
            appliedPatchIds = setOf("2026-12"),
            assetMap = assets,
            localBuiltAt = "2026-12-02T11:19:34Z",
        )
        assertTrue(alreadyUpToDate.isEmpty())
    }

    @Test
    fun appVersionComparator_andReleaseParser_workCorrectly() {
        assertTrue(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("v1.38", "1.37"))
        assertTrue(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("v1.100", "1.99"))
        assertTrue(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("v2.0", "1.99"))
        assertFalse(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("v1.37", "1.37"))
        assertFalse(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("v1.36", "1.37"))
        assertFalse(com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer("BASE", "1.37"))

        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val relJson = """
            {
              "tag_name": "v1.38",
              "html_url": "https://github.com/SaidAuita/RuBooks/releases/tag/v1.38",
              "body": "Auto-update support",
              "assets": [
                { "name": "checksum.txt", "browser_download_url": "https://example.com/c.txt", "size": 100 },
                { "name": "RuBooks-v1.38.apk", "browser_download_url": "https://example.com/RuBooks-v1.38.apk", "size": 98000000 }
              ]
            }
        """.trimIndent()
        val parsed = com.rubooks.app.data.catalog.AppUpdater.parseReleaseObject(
            kotlinx.serialization.json.Json.parseToJsonElement(relJson).let { it as kotlinx.serialization.json.JsonObject },
        )
        assertNotNull(parsed)
        assertEquals("v1.38", parsed!!.tagName)
        assertEquals("1.38", parsed.versionName)
        assertEquals("RuBooks-v1.38.apk", parsed.apkName)
        assertEquals(98000000L, parsed.apkSizeBytes)
        assertEquals("Auto-update support", parsed.releaseNotes)
    }

    @Test
    fun `settings export and import roundtrip preserves playbackHistory and remains backward compatible`() = runTest {
        val srcStore = InMemoryPreferencesDataStore()
        val srcSecrets = InMemoryServerSecretStore()
        val srcRepo = SettingsRepository(
            store = srcStore,
            secretStore = srcSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        srcRepo.completeOnboarding()

        val history = listOf(
            com.rubooks.app.data.library.BookProgressRecord(
                bookId = "123456",
                title = "Локальная книга",
                author = "Иван Автор",
                folderPath = "/storage/emulated/0/Audiobooks/Book1",
                coverPath = null,
                lastChapterIndex = 3,
                lastPositionMs = 145_000L,
                totalChapters = 18,
                updatedAtMs = 1_700_000_000_000L,
            ),
            com.rubooks.app.data.library.BookProgressRecord(
                bookId = "smb:lib_1:Fantasy\\Book2",
                title = "Книга по Wi-Fi",
                author = "Петр Чтец",
                folderPath = "Fantasy\\Book2",
                coverPath = null,
                lastChapterIndex = 7,
                lastPositionMs = 520_000L,
                totalChapters = 24,
                updatedAtMs = 1_700_000_500_000L,
            ),
        )

        val exportedJson = srcRepo.exportSettingsToJson(
            appVersionName = "1.39",
            appVersionCode = 139,
            playbackHistory = history,
        )
        assertTrue(exportedJson.contains("playbackHistory"))
        assertTrue(exportedJson.contains("smb:lib_1:Fantasy\\\\Book2"))

        val dstStore = InMemoryPreferencesDataStore()
        val dstSecrets = InMemoryServerSecretStore()
        val dstRepo = SettingsRepository(
            store = dstStore,
            secretStore = dstSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )

        val summary = dstRepo.importSettingsFromJson(exportedJson).getOrThrow()
        assertEquals(2, summary.historyCount)
        assertEquals(listOf("smb:lib_1:Fantasy\\Book2", "123456"), summary.playbackHistory.map { it.bookId })
        assertEquals(7, summary.playbackHistory[0].lastChapterIndex)
        assertEquals(520_000L, summary.playbackHistory[0].lastPositionMs)

        // Backward compatibility: backup without playbackHistory field
        val legacyJson = """{"app":"RuBooks","formatVersion":1,"showCovers":true}"""
        val legacySummary = dstRepo.importSettingsFromJson(legacyJson).getOrThrow()
        assertEquals(0, legacySummary.historyCount)
        assertTrue(legacySummary.playbackHistory.isEmpty())
    }

    @Test
    fun `remapHistoryBookId updates library source id and keeps local or server ids`() {
        val remap = mapOf("lib_old" to "lib_new")
        assertEquals(
            "smb:lib_new:Author\\Book",
            SettingsRepository.remapHistoryBookId("smb:lib_old:Author\\Book", remap),
        )
        assertEquals(
            "smb:Author\\Book",
            SettingsRepository.remapHistoryBookId("smb:Author\\Book", remap),
        )
        assertEquals(
            "654321",
            SettingsRepository.remapHistoryBookId("654321", remap),
        )
    }

    @Test
    fun `bookToServerUploader detectTopFolder and buildUploadPlan match torrent files accurately`() {
        val withRoot = listOf(
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Author - Book\\01.mp3", 10L),
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Author - Book\\02.mp3", 20L),
        )
        assertEquals("Author - Book", com.rubooks.app.data.torrents.BookToServerUploader.detectTopFolder(withRoot))

        val flat = listOf(
            com.rubooks.app.torrent.ParsedTorrentFileEntry("01.mp3", 10L),
            com.rubooks.app.torrent.ParsedTorrentFileEntry("02.mp3", 20L),
        )
        assertNull(com.rubooks.app.data.torrents.BookToServerUploader.detectTopFolder(flat))

        val tempDir = kotlin.io.path.createTempDirectory("rubooks_upload_plan").toFile()
        try {
            val audioDir = java.io.File(tempDir, "12345_MyBook").apply { mkdirs() }
            val f1 = java.io.File(audioDir, "01.mp3").apply { writeBytes(ByteArray(10) { 1 }) }
            val f2 = java.io.File(audioDir, "02.mp3").apply { writeBytes(ByteArray(20) { 2 }) }
            val cov = java.io.File(audioDir, "cover.jpg").apply { writeBytes(ByteArray(600) { 3 }) }

            val plan = com.rubooks.app.data.torrents.BookToServerUploader.buildUploadPlan(
                localAudioDir = audioDir,
                searchRootDir = audioDir,
                remoteBaseDir = "books\\Author\\Book",
                torrentFiles = withRoot,
            )
            assertTrue(plan.torrentMatched)
            assertEquals("Author - Book", plan.torrentTopFolder)
            assertEquals(3, plan.specs.size)
            assertEquals("books\\Author\\Book\\Author - Book\\01.mp3", plan.specs.first { it.localFile == f1 }.remoteRelativePath)
            assertEquals("books\\Author\\Book\\Author - Book\\02.mp3", plan.specs.first { it.localFile == f2 }.remoteRelativePath)
            assertEquals("books\\Author\\Book\\Author - Book\\cover.jpg", plan.specs.first { it.localFile == cov }.remoteRelativePath)

            // Size mismatch -> fallback plain upload without torrent match
            val mismatched = listOf(
                com.rubooks.app.torrent.ParsedTorrentFileEntry("Author - Book\\01.mp3", 999L),
                com.rubooks.app.torrent.ParsedTorrentFileEntry("Author - Book\\02.mp3", 20L),
            )
            val fallbackPlan = com.rubooks.app.data.torrents.BookToServerUploader.buildUploadPlan(
                localAudioDir = audioDir,
                searchRootDir = audioDir,
                remoteBaseDir = "books\\Author\\Book",
                torrentFiles = mismatched,
            )
            assertFalse(fallbackPlan.torrentMatched)
            assertNull(fallbackPlan.torrentTopFolder)
            assertTrue(fallbackPlan.specs.any { it.remoteRelativePath == "books\\Author\\Book\\01.mp3" })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `appUpdater parses apk filenames and picks newest version or newest mtime from SMB`() {
        assertEquals("1.41", com.rubooks.app.data.catalog.AppUpdater.parseVersionFromApkFileName("RuBooks-v1.41.apk"))
        assertEquals("1.41", com.rubooks.app.data.catalog.AppUpdater.parseVersionFromApkFileName("RuBooks-1.41.apk"))
        assertNull(com.rubooks.app.data.catalog.AppUpdater.parseVersionFromApkFileName("app-release.apk"))

        val list = listOf(
            com.rubooks.app.data.torrent.SmbApkCandidate("RuBooks-v1.39.apk", "releases\\RuBooks-v1.39.apk", 98_000_000L, 1000L),
            com.rubooks.app.data.torrent.SmbApkCandidate("RuBooks-v1.41.apk", "releases\\RuBooks-v1.41.apk", 99_000_000L, 2000L),
            com.rubooks.app.data.torrent.SmbApkCandidate("RuBooks-v1.41-fix.apk", "releases\\RuBooks-v1.41-fix.apk", 99_100_000L, 5000L),
        )
        val picked = com.rubooks.app.data.catalog.AppUpdater.pickBestSmbRelease(list, "\\\\PC\\0\\RuBooks\\releases")
        assertNotNull(picked)
        assertTrue(picked!!.isFromDevSmb)
        assertEquals("v1.41", picked.tagName)
        assertEquals("RuBooks-v1.41-fix.apk", picked.apkName)
        assertEquals(5000L, picked.modifiedAtMs)
    }

    @Test
    fun `developer mode settings and SMB password persist across export and import`() = runTest {
        val srcStore = InMemoryPreferencesDataStore()
        val srcSecrets = InMemoryServerSecretStore()
        val srcRepo = SettingsRepository(
            store = srcStore,
            secretStore = srcSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        srcRepo.setDeveloperModeEnabled(true)
        srcRepo.saveDeveloperApkSmbConfig(
            useSmb = true,
            uncPath = "\\\\TEST-PC\\share\\RuBooks\\releases",
            username = "devuser",
            password = "devpassword",
            anonymous = false,
        )

        val snap = srcRepo.getSnapshot()
        assertTrue(snap.developerModeEnabled)
        assertTrue(snap.devApkUseSmb)
        val smbCfg = srcRepo.resolveDeveloperApkSmbConfig()
        assertNotNull(smbCfg)
        assertEquals("TEST-PC", smbCfg?.host)
        assertEquals("share", smbCfg?.share)
        assertEquals("RuBooks/releases", smbCfg?.subPath)
        assertEquals("devpassword", smbCfg?.password)

        val exportedJson = srcRepo.exportSettingsToJson(appVersionName = "1.41", appVersionCode = 141)

        val dstStore = InMemoryPreferencesDataStore()
        val dstSecrets = InMemoryServerSecretStore()
        val dstRepo = SettingsRepository(
            store = dstStore,
            secretStore = dstSecrets,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        dstRepo.importSettingsFromJson(exportedJson).getOrThrow()

        val restoredCfg = dstRepo.resolveDeveloperApkSmbConfig()
        assertNotNull(restoredCfg)
        assertEquals("TEST-PC", restoredCfg?.host)
        assertEquals("devpassword", restoredCfg?.password)
    }

    @Test
    fun `smbWatchClient parses multi-homed NBNS response and prioritizes local subnet`() {
        // Synthetic NBNS positive response with 1 answer containing 2 IPv4 addresses (virtual 192.168.85.1 and LAN 192.168.0.7)
        val header = byteArrayOf(
            0x52, 0x42, // txId
            0x85.toByte(), 0x00, // response, no error
            0x00, 0x00, // QDCOUNT = 0
            0x00, 0x01, // ANCOUNT = 1
            0x00, 0x00, 0x00, 0x00,
        )
        val name = byteArrayOf(0x20) + ByteArray(32) { 'A'.code.toByte() } + byteArrayOf(0x00)
        val rrMeta = byteArrayOf(
            0x00, 0x20, // TYPE = NB
            0x00, 0x01, // CLASS = IN
            0x00, 0x00, 0x01, 0x2C, // TTL
            0x00, 0x0C, // RDLENGTH = 12 (2 entries x 6 bytes)
        )
        val rdata = byteArrayOf(
            0x00, 0x00, 192.toByte(), 168.toByte(), 85.toByte(), 1,
            0x00, 0x00, 192.toByte(), 168.toByte(), 0, 7,
        )
        val pkt = header + name + rrMeta + rdata
        val ips = SmbWatchClient.parseNbnsResponseIps(pkt, pkt.size, 0x52, 0x42)
        assertEquals(listOf("192.168.85.1", "192.168.0.7"), ips)

        val prioritized = SmbWatchClient.prioritizeLocalSubnetCandidates(
            candidates = listOf("192.168.85.1", "172.19.0.1", "192.168.0.7"),
            localPrefixes = listOf("192.168.0."),
        )
        assertEquals(listOf("192.168.0.7", "192.168.85.1", "172.19.0.1"), prioritized)
    }

    @Test
    fun `playbackProgressMigrationHelper selects fallback position and matches migrated smb paths`() {
        val candidateFromFallback = PlaybackProgressMigrationHelper.selectBestProgressCandidate(
            all = emptyMap(),
            oldBookIds = listOf("/storage/emulated/0/Download/RuBooks/Books/Blindsight"),
            oldFolderPath = "/storage/emulated/0/Download/RuBooks/Books/Blindsight",
            fallbackChapterIndex = 4,
            fallbackPositionMs = 123_456L,
            fallbackTotalChapters = 20,
            fallbackTitle = "Город в Нигде",
            fallbackAuthor = "Крауч Блейк",
            nowMs = 5000L,
        )
        assertNotNull(candidateFromFallback)
        assertEquals(4, candidateFromFallback?.lastChapterIndex)
        assertEquals(123_456L, candidateFromFallback?.lastPositionMs)

        val migratedRecord = BookProgressRecord(
            bookId = "smb:srv1:_AudioBook\\Крауч\\Город в Нигде\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
            title = "Город в Нигде",
            author = "Крауч Блейк",
            folderPath = "_AudioBook\\Крауч\\Город в Нигде\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
            coverPath = null,
            lastChapterIndex = 4,
            lastPositionMs = 123_456L,
            totalChapters = 20,
            updatedAtMs = 9999L,
        )
        val allProgress = mapOf(migratedRecord.bookId to migratedRecord)

        // Case 1: Opened from ManagedTaskCard whose smbRelativePath lost torrentTopFolder during syncTasks
        val remoteFromTask = RemoteServerBook(
            name = "Город в Нигде",
            relativePath = "_AudioBook\\Крауч\\Город в Нигде",
            isDirectory = true,
            totalSizeBytes = 1024L,
            sourceId = "srv1",
            files = listOf(
                RemoteServerAudioFile(
                    relativePath = "_AudioBook\\Крауч\\Город в Нигде\\Крауч Блейк – Город в Нигде [Олег Булдаков]\\01.mp3",
                    name = "01.mp3",
                    sizeBytes = 1024L,
                ),
            ),
        )
        val foundFromTask = PlaybackProgressMigrationHelper.findProgressForRemoteBook(remoteFromTask, allProgress)
        assertNotNull(foundFromTask)
        assertEquals(4, foundFromTask?.lastChapterIndex)
        assertEquals(123_456L, foundFromTask?.lastPositionMs)

        // Case 2: Opened from HomeServer (sourceId == null, different root subPath prefix)
        val remoteFromHome = RemoteServerBook(
            name = "Крауч Блейк – Город в Нигде [Олег Булдаков]",
            relativePath = "Крауч\\Город в Нигде\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
            isDirectory = true,
            totalSizeBytes = 1024L,
            sourceId = null,
            files = emptyList(),
        )
        val foundFromHome = PlaybackProgressMigrationHelper.findProgressForRemoteBook(remoteFromHome, allProgress)
        assertNotNull(foundFromHome)
        assertEquals(4, foundFromHome?.lastChapterIndex)
        assertEquals(123_456L, foundFromHome?.lastPositionMs)
    }

    @Test
    fun `bookFolderMatcher matches nested author book torrent folders and managed tasks`() {
        val task = ManagedTorrentTaskRecord(
            taskUid = "uid-1",
            topicId = "5551234",
            serverId = "srv1",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
            title = "Мертвые души",
            author = "Гоголь Николай",
            magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            templateId = "author_title",
            relativePath = "Гоголь\\Гоголь Николай - Мертвые души",
            targetSavePath = "toorent_ready/_AudioBook/Гоголь/Гоголь Николай - Мертвые души",
            smbRelativePath = "Гоголь\\Гоголь Николай - Мертвые души",
        )

        val unwrappedRemote = RemoteServerBook(
            name = "Николай Гоголь - Мертвые души (чит. Иван Литвинов)",
            relativePath = "_AudioBook\\Гоголь\\Гоголь Николай - Мертвые души\\Николай Гоголь - Мертвые души (чит. Иван Литвинов)",
            isDirectory = true,
            totalSizeBytes = 2048L,
            files = listOf(
                RemoteServerAudioFile(
                    relativePath = "_AudioBook\\Гоголь\\Гоголь Николай - Мертвые души\\Николай Гоголь - Мертвые души (чит. Иван Литвинов)\\01. Мертвые души.mp3",
                    name = "01. Мертвые души.mp3",
                    sizeBytes = 2048L,
                ),
            ),
        )
        assertEquals(task, BookFolderMatcher.findManagedMatch(unwrappedRemote, listOf(task)))

        // Even if collapsed to top-level author folder, nested audio file path still links to task and tracked book
        val collapsedRemote = RemoteServerBook(
            name = "Гоголь",
            relativePath = "_AudioBook\\Гоголь",
            isDirectory = true,
            totalSizeBytes = 2048L,
            files = unwrappedRemote.files,
        )
        assertEquals(task, BookFolderMatcher.findManagedMatch(collapsedRemote, listOf(task)))

        val tracked = HomeTrackedBook(
            topicId = "5551234",
            title = "Мертвые души",
            author = "Гоголь Николай",
        )
        assertEquals(unwrappedRemote, BookFolderMatcher.findMatch(tracked, listOf(unwrappedRemote)))
    }

    @Test
    fun `bookToServerUploader avoids self-collision suffix when re-uploading same book`() {
        val existingPelevin = ManagedTorrentTaskRecord(
            taskUid = "uid-pelevin",
            topicId = "6849136",
            serverId = "srv1",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
            infoHash = "428822f21cc00ed60ccfe3cd3776f3a6510da969",
            title = "Возвращение Синей Бороды",
            author = "Пелевин",
            magnetUrl = "magnet:?xt=urn:btih:428822f21cc00ed60ccfe3cd3776f3a6510da969",
            templateId = PathTemplateEngine.PRESET_AUTHOR_ID,
            relativePath = "Пелевин/Пелевин Виктор - Возвращение Синей Бороды",
            targetSavePath = "T:\\toorent_ready\\_AudioBook\\Пелевин\\Пелевин Виктор - Возвращение Синей Бороды",
        )
        val otherBook = ManagedTorrentTaskRecord(
            taskUid = "uid-other",
            topicId = "9999999",
            serverId = "srv1",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
            infoHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = "Другая книга",
            author = "Пелевин",
            magnetUrl = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            templateId = PathTemplateEngine.PRESET_AUTHOR_ID,
            relativePath = "Пелевин/Другая книга",
            targetSavePath = "T:\\toorent_ready\\_AudioBook\\Пелевин\\Другая книга",
        )

        val matched = com.rubooks.app.data.torrents.BookToServerUploader.findExistingManagedTask(
            serverTasks = listOf(existingPelevin, otherBook),
            topicId = "6849136",
            infoHash = "428822f21cc00ed60ccfe3cd3776f3a6510da969",
        )
        assertEquals(existingPelevin, matched)

        val otherPaths = com.rubooks.app.data.torrents.BookToServerUploader.collectOtherRelativePaths(
            serverTasks = listOf(existingPelevin, otherBook),
            existingSame = matched,
            topicId = "6849136",
            infoHash = "428822f21cc00ed60ccfe3cd3776f3a6510da969",
        )
        assertEquals(setOf("Пелевин/Другая книга"), otherPaths)

        val metaSame = com.rubooks.app.data.torrents.BookPathMetadata(
            topicId = "6849136",
            author = "Пелевин",
            title = "Пелевин Виктор - Возвращение Синей Бороды",
            rawTitle = "Пелевин Виктор - Возвращение Синей Бороды",
            genre = "",
            yearWritten = "",
            yearRelease = "",
            yearTorrent = "",
            reader = "",
            series = "",
            sequence = "",
            bookType = com.rubooks.app.data.torrents.BookMediaType.AUDIOBOOK,
            language = "",
            publisher = "",
            format = "",
        )
        val renderedSame = PathTemplateEngine.render(
            pattern = "{author}/{title}",
            metadata = metaSame,
            windowsLibraryRoot = "T:\\toorent_ready\\_AudioBook",
            existingRelativePaths = otherPaths,
        )
        assertEquals("Пелевин/Пелевин Виктор - Возвращение Синей Бороды", renderedSame.relativePath)

        // Genuine collision with a DIFFERENT book (different topicId) still gets [topicId]
        val metaCollision = metaSame.copy(topicId = "1234567", title = "Другая книга", rawTitle = "Другая книга")
        val renderedCollision = PathTemplateEngine.render(
            pattern = "{author}/{title}",
            metadata = metaCollision,
            windowsLibraryRoot = "T:\\toorent_ready\\_AudioBook",
            existingRelativePaths = otherPaths,
        )
        assertEquals("Пелевин/Другая книга [1234567]", renderedCollision.relativePath)
    }

    @Test
    fun `libraryScanner merges multi-disc subfolders into single book directory and preserves natural track order`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rubooks_multidisc").toFile()
        try {
            val authorDir = java.io.File(tempRoot, "Булгаков").apply { mkdirs() }
            val begDir = java.io.File(authorDir, "Булгаков Михаил - Бег [Александр Клюквин]").apply { mkdirs() }
            val d1 = java.io.File(begDir, "001").apply { mkdirs() }
            val d2 = java.io.File(begDir, "002").apply { mkdirs() }
            java.io.File(d1, "00002.mp3").writeBytes(byteArrayOf(1, 2, 3))
            java.io.File(d1, "00010.mp3").writeBytes(byteArrayOf(1, 2, 3))
            java.io.File(d2, "00093.mp3").writeBytes(byteArrayOf(1, 2, 3))

            val otherBookDir = java.io.File(authorDir, "Мастер и Маргарита").apply { mkdirs() }
            java.io.File(otherBookDir, "01.mp3").writeBytes(byteArrayOf(1, 2, 3))

            val foundDirs = linkedSetOf<java.io.File>()
            com.rubooks.app.data.library.LibraryScanner.collectAudioDirectories(tempRoot, depth = 0, out = foundDirs)

            assertEquals(setOf(begDir.absolutePath, otherBookDir.absolutePath), foundDirs.map { it.absolutePath }.toSet())

            val collectedFiles = com.rubooks.app.data.library.LibraryScanner.collectLocalBookAudioFiles(begDir)
            assertEquals(listOf("00002.mp3", "00010.mp3", "00093.mp3"), collectedFiles.map { it.name })
            assertEquals(
                listOf("001 / 00002", "001 / 00010", "002 / 00093"),
                collectedFiles.map { com.rubooks.app.data.library.AudioFileFormats.chapterDisplayTitle(begDir, it) },
            )
            val flatTrack = java.io.File(otherBookDir, "15.mp3")
            assertEquals("15", com.rubooks.app.data.library.AudioFileFormats.chapterDisplayTitle(otherBookDir, flatTrack))
            assertEquals("", com.rubooks.app.data.library.AudioFileFormats.relativeParentDir(otherBookDir, flatTrack))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `chapterDisplayTitle never leaks full filesystem path for flat or external files`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rubooks_chapter_titles").toFile()
        try {
            val bookDir = java.io.File(tempRoot, "6657612_Булгаков_Мастер")
            val nestedDir = java.io.File(bookDir, "CD1/Part2")
            val flatFile = java.io.File(bookDir, "15.mp3")
            val nestedFile = java.io.File(nestedDir, "03.mp3")
            val outsideFile = java.io.File(tempRoot, "other/99.mp3")

            assertEquals("15", com.rubooks.app.data.library.AudioFileFormats.chapterDisplayTitle(bookDir, flatFile))
            assertEquals("CD1/Part2 / 03", com.rubooks.app.data.library.AudioFileFormats.chapterDisplayTitle(bookDir, nestedFile))
            assertEquals("99", com.rubooks.app.data.library.AudioFileFormats.chapterDisplayTitle(bookDir, outsideFile))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `default catalog settings use recent torrent sort newest first and persist across reload`() = kotlinx.coroutines.runBlocking {
        val store = InMemoryPreferencesDataStore()
        val secretStore = InMemoryServerSecretStore()
        val repo = SettingsRepository(
            store = store,
            secretStore = secretStore,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        val initial = repo.getSnapshot()
        assertEquals(SortOrder.RECENT, initial.catalogSortOrder)
        assertFalse(initial.catalogSortAscending)
        assertTrue(initial.catalogOnlyWithMagnet)
        assertFalse(initial.catalogOnlyWithCover)
        assertEquals(com.rubooks.app.data.model.CatalogSearchScope.ALL, initial.catalogSearchScope)
        assertNull(initial.catalogSelectedCategory)
        assertTrue(initial.catalogHiddenCategories.isEmpty())

        repo.setCatalogFilterPreferences(
            selectedCategory = "Фантастика",
            onlyWithMagnet = false,
            onlyWithCover = true,
            sortOrder = SortOrder.SIZE,
            sortAscending = true,
            searchScope = com.rubooks.app.data.model.CatalogSearchScope.PERFORMER,
        )
        repo.setCatalogHiddenCategories(setOf("Ислам", "Бизнес"))
        val updated = repo.getSnapshot()
        assertEquals("Фантастика", updated.catalogSelectedCategory)
        assertFalse(updated.catalogOnlyWithMagnet)
        assertTrue(updated.catalogOnlyWithCover)
        assertEquals(SortOrder.SIZE, updated.catalogSortOrder)
        assertTrue(updated.catalogSortAscending)
        assertEquals(com.rubooks.app.data.model.CatalogSearchScope.PERFORMER, updated.catalogSearchScope)
        assertEquals(setOf("Ислам", "Бизнес"), updated.catalogHiddenCategories)

        val repo2 = SettingsRepository(
            store = store,
            secretStore = secretStore,
            defaultDownloadPathProvider = { "/storage/emulated/0/Download/RuBooks/Books" },
            defaultWatchPathProvider = { "/storage/emulated/0/Download/RuBooks/WatchFolder" },
            existingLocalDataChecker = { false },
        )
        val restored = repo2.getSnapshot()
        assertEquals("Фантастика", restored.catalogSelectedCategory)
        assertFalse(restored.catalogOnlyWithMagnet)
        assertTrue(restored.catalogOnlyWithCover)
        assertEquals(SortOrder.SIZE, restored.catalogSortOrder)
        assertTrue(restored.catalogSortAscending)
        assertEquals(com.rubooks.app.data.model.CatalogSearchScope.PERFORMER, restored.catalogSearchScope)
        assertEquals(setOf("Ислам", "Бизнес"), restored.catalogHiddenCategories)
    }

    @Test
    fun `remoteTorrentLinker evaluates file byte sizes computes save path and checks linked state`() {
        val remoteFiles = listOf(
            RemoteServerAudioFile(relativePath = "Audiobook\\Пратчетт\\Правда\\01.mp3", name = "01.mp3", sizeBytes = 10_000L),
            RemoteServerAudioFile(relativePath = "Audiobook\\Пратчетт\\Правда\\02.mp3", name = "02.mp3", sizeBytes = 20_000L),
            RemoteServerAudioFile(relativePath = "Audiobook\\Пратчетт\\Правда\\03.mp3", name = "03.mp3", sizeBytes = 30_000L),
        )
        val torrentEntries = listOf(
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Терри Пратчетт. Правда/cover.jpg", 500L),
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Терри Пратчетт. Правда/01.mp3", 10_000L),
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Терри Пратчетт. Правда/02.mp3", 20_000L),
            com.rubooks.app.torrent.ParsedTorrentFileEntry("Терри Пратчетт. Правда/03.mp3", 30_000L),
        )
        val stats = com.rubooks.app.data.torrents.RemoteTorrentLinker.evaluateCandidateFiles(remoteFiles, torrentEntries)
        assertEquals(3, stats.matchedAudioCount)
        assertEquals(3, stats.torrentAudioCount)
        assertEquals(1.0f, stats.sizeMatchRatio, 0.001f)

        val synoProfile = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "dom",
            name = "Дом",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
            libraryRootPath = "install/Audiobook",
            smbShareUnc = "\\\\192.168.1.30\\install\\Audiobook",
        )
        val exactPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = synoProfile,
            remoteRelativePath = "Audiobook\\Терри Пратчетт\\Терри Пратчетт. Правда",
            remoteIsDirectory = true,
            remoteName = "Терри Пратчетт. Правда",
            smbSubRoot = "Audiobook",
            torrentTopFolder = "Терри Пратчетт. Правда",
        )
        assertEquals("install/Audiobook/Терри Пратчетт", exactPlan.targetSavePath)
        assertFalse(exactPlan.needsFolderRename)

        val mismatchSynoPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = synoProfile,
            remoteRelativePath = "Audiobook\\Терри Пратчетт\\Правда",
            remoteIsDirectory = true,
            remoteName = "Правда",
            smbSubRoot = "Audiobook",
            torrentTopFolder = "Терри Пратчетт - Правда [Олег Булдаков]",
        )
        assertTrue(mismatchSynoPlan.needsFolderRename)
        assertFalse(mismatchSynoPlan.supportsAutoRename)

        val qbitProfile = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "work",
            name = "Работа",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
            libraryRootPath = "T:\\toorent_ready\\_AudioBook",
            smbShareUnc = "\\\\server\\toorent_ready\\_AudioBook",
        )
        val qbitPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = qbitProfile,
            remoteRelativePath = "_AudioBook\\Терри Пратчетт\\Правда",
            remoteIsDirectory = true,
            remoteName = "Правда",
            smbSubRoot = "_AudioBook",
            torrentTopFolder = "Терри Пратчетт - Правда [Олег Булдаков]",
        )
        assertEquals("T:\\toorent_ready\\_AudioBook\\Терри Пратчетт", qbitPlan.targetSavePath)
        assertTrue(qbitPlan.needsFolderRename)
        assertTrue(qbitPlan.supportsAutoRename)

        val remote = RemoteServerBook(
            name = "Правда",
            relativePath = "Audiobook\\Терри Пратчетт\\Правда",
            isDirectory = true,
            totalSizeBytes = 60_000L,
            files = remoteFiles,
            matchedTopicId = "55555",
        )
        val taskOnOther = ManagedTorrentTaskRecord(
            taskUid = "u1",
            topicId = "55555",
            serverId = "work",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.QBITTORRENT,
            title = "Правда",
            magnetUrl = "magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678",
            templateId = PathTemplateEngine.PRESET_AUTHOR_ID,
            relativePath = "Терри Пратчетт/Правда",
            targetSavePath = "T:\\toorent_ready\\_AudioBook\\Терри Пратчетт",
            smbRelativePath = "Терри Пратчетт\\Правда",
            isDispatched = true,
        )
        val taskOnDom = taskOnOther.copy(
            taskUid = "u2",
            serverId = "dom",
            clientType = com.rubooks.app.data.torrents.TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
            isDispatched = true,
        )
        assertFalse(com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(remote, listOf(taskOnOther), "dom"))
        assertFalse(com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(remote, listOf(taskOnDom.copy(isDispatched = false)), "dom"))
        assertTrue(com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(remote, listOf(taskOnDom), "dom"))

        // Nested wrapper folder on SMB: exact suffix match avoids rename & avoids re-downloading
        val trofimovRemoteFiles = listOf(
            RemoteServerAudioFile(
                name = "01.mp3",
                relativePath = "_AudioBook\\Audiobook\\Трофимов\\Трофимов Ерофей - Свет волчьей луны. Книга первая\\Трофимов Ерофей_Свет волчьей луны 1 _[Пожилой Ксеноморф]\\01.mp3",
                sizeBytes = 55_000L,
            ),
        )
        val trofimovTorrentEntries = listOf(
            com.rubooks.app.torrent.ParsedTorrentFileEntry(
                relativePath = "Трофимов Ерофей_Свет волчьей луны 1 _[Пожилой Ксеноморф]/01.mp3",
                sizeBytes = 55_000L,
            ),
        )
        val trofimovPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = qbitProfile,
            remoteRelativePath = "_AudioBook\\Audiobook\\Трофимов\\Трофимов Ерофей - Свет волчьей луны. Книга первая",
            remoteIsDirectory = true,
            remoteName = "Трофимов Ерофей - Свет волчьей луны. Книга первая",
            smbSubRoot = "_AudioBook",
            torrentTopFolder = "Трофимов Ерофей_Свет волчьей луны 1 _[Пожилой Ксеноморф]",
            remoteFiles = trofimovRemoteFiles,
            torrentFiles = trofimovTorrentEntries,
        )
        assertEquals(
            "T:\\toorent_ready\\_AudioBook\\Audiobook\\Трофимов\\Трофимов Ерофей - Свет волчьей луны. Книга первая",
            trofimovPlan.targetSavePath,
        )
        assertFalse(trofimovPlan.needsFolderRename)

        // Live qBittorrent seeding torrent (even if missing from RuBooks DB) is detected as already linked
        val crouchRemote = RemoteServerBook(
            name = "Крауч Блейк – Город в Нигде [Олег Булдаков]",
            relativePath = "_AudioBook\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
            isDirectory = true,
            totalSizeBytes = 789_700_000L,
            files = listOf(
                RemoteServerAudioFile(
                    relativePath = "_AudioBook\\Крауч Блейк – Город в Нигде [Олег Булдаков]\\01.mp3",
                    name = "01.mp3",
                    sizeBytes = 789_700_000L,
                ),
            ),
        )
        val liveQbitTask = com.rubooks.app.data.torrents.ManagedRemoteTaskInfo(
            remoteTaskId = "f80f2ca91c11608739d5afa8205c809cf28d5b64",
            infoHash = "f80f2ca91c11608739d5afa8205c809cf28d5b64",
            title = "Крауч Блейк – Город в Нигде [Олег Булдаков]",
            savePath = "\\\\server\\toorent_ready\\_AudioBook",
            contentPath = "\\\\server\\toorent_ready\\_AudioBook\\Крауч Блейк – Город в Нигде [Олег Булдаков]",
            status = com.rubooks.app.data.torrents.ManagedTaskStatus.SEEDING,
            progress = 1f,
            totalBytes = 789_700_000L,
            downloadedBytes = 789_700_000L,
            downloadSpeedBps = 0L,
            uploadSpeedBps = 0L,
        )
        assertTrue(
            com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(
                remote = crouchRemote,
                tasks = emptyList(),
                activeServerId = "work",
                liveTasks = listOf(liveQbitTask),
                activeProfile = qbitProfile,
            ),
        )

        // Translit folder on SMB suggests clean Russian catalog/torrent name for in-place SMB rename
        val translitFiles = listOf(
            RemoteServerAudioFile(
                relativePath = "Audiobook\\01. Shekli Robert - Osobyj staratelskij\\01.mp3",
                name = "01.mp3",
                sizeBytes = 52_900_000L,
            ),
        )
        val flatPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = synoProfile,
            remoteRelativePath = "Audiobook\\01. Shekli Robert - Osobyj staratelskij",
            remoteIsDirectory = true,
            remoteName = "01. Shekli Robert - Osobyj staratelskij",
            smbSubRoot = "Audiobook",
            torrentTopFolder = null,
            remoteFiles = translitFiles,
            torrentFiles = listOf(com.rubooks.app.torrent.ParsedTorrentFileEntry("01.mp3", 52_900_000L)),
            suggestedCatalogName = "Роберт Шекли - Особый старательский",
        )
        assertEquals("Роберт Шекли - Особый старательский", flatPlan.suggestedRenameName)
        assertEquals("01. Shekli Robert - Osobyj staratelskij", flatPlan.actualDiskBookRel)

        val wrappedPlan = com.rubooks.app.data.torrents.RemoteTorrentLinker.computeTargetSavePathForRemote(
            profile = synoProfile,
            remoteRelativePath = "Audiobook\\01. Shekli Robert - Osobyj staratelskij",
            remoteIsDirectory = true,
            remoteName = "01. Shekli Robert - Osobyj staratelskij",
            smbSubRoot = "Audiobook",
            torrentTopFolder = "Шекли Роберт - Особый старательский [Иван Литвинов]",
            remoteFiles = translitFiles,
            torrentFiles = listOf(
                com.rubooks.app.torrent.ParsedTorrentFileEntry(
                    "Шекли Роберт - Особый старательский [Иван Литвинов]/01.mp3",
                    52_900_000L,
                ),
            ),
            suggestedCatalogName = "Роберт Шекли - Особый старательский",
        )
        assertEquals("Шекли Роберт - Особый старательский [Иван Литвинов]", wrappedPlan.suggestedRenameName)
        assertTrue(wrappedPlan.needsFolderRename)
    }

    @Test
    fun `resolveSaveTargetForContent avoids double nesting and protects flat files from spilling into shared root`() {
        val meta = com.rubooks.app.data.torrents.BookPathMetadata(
            topicId = "6837078",
            author = "Каменистый",
            title = "Каменистый Артем - Альфа-ноль 11",
            rawTitle = "Каменистый Артем - Альфа-ноль 11",
            genre = "Фантастика",
            yearWritten = "",
            yearRelease = "",
            yearTorrent = "",
            reader = "Игорь Ященко",
            series = "",
            sequence = "",
            bookType = BookMediaType.AUDIOBOOK,
            language = "",
            publisher = "",
            format = "",
        )
        val winRoot = "T:\\toorent_ready\\_AudioBook"
        val synoRoot = "install/Audiobook"

        // 1. {author}/{title} + torrent with own root folder -> drops redundant {title}
        val renderedAuthorTitle = PathTemplateEngine.render(
            pattern = "{author}/{title}",
            metadata = meta,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
        )
        val wrappedRes = PathTemplateEngine.resolveSaveTargetForContent(
            render = renderedAuthorTitle,
            hasOwnTopFolder = true,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            fallbackBookFolderName = meta.title,
        )
        assertEquals("Каменистый", wrappedRes.relativePath)
        assertEquals("T:\\toorent_ready\\_AudioBook\\Каменистый", wrappedRes.windowsFullPath)
        assertEquals("install/Audiobook/Каменистый", wrappedRes.synologyDestination)

        // 2. {author}/{title} + flat torrent -> keeps dedicated book folder {author}/{title}
        val flatRes = PathTemplateEngine.resolveSaveTargetForContent(
            render = renderedAuthorTitle,
            hasOwnTopFolder = false,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            fallbackBookFolderName = meta.title,
        )
        assertEquals("Каменистый/Каменистый Артем - Альфа-ноль 11", flatRes.relativePath)
        assertEquals("T:\\toorent_ready\\_AudioBook\\Каменистый\\Каменистый Артем - Альфа-ноль 11", flatRes.windowsFullPath)

        // 3. {title} + torrent with own root folder -> goes directly under library root (single folder)
        val renderedTitleOnly = PathTemplateEngine.render(
            pattern = "{title}",
            metadata = meta,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
        )
        val titleWrappedRes = PathTemplateEngine.resolveSaveTargetForContent(
            render = renderedTitleOnly,
            hasOwnTopFolder = true,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            fallbackBookFolderName = meta.title,
        )
        assertEquals("", titleWrappedRes.relativePath)
        assertEquals("T:\\toorent_ready\\_AudioBook", titleWrappedRes.windowsFullPath)
        assertEquals("install/Audiobook", titleWrappedRes.synologyDestination)

        // 4. {author} (organizational only) + flat files -> auto-appends book folder so files do not mix in author dir
        val renderedAuthorOnly = PathTemplateEngine.render(
            pattern = "{author}",
            metadata = meta,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
        )
        val authorFlatRes = PathTemplateEngine.resolveSaveTargetForContent(
            render = renderedAuthorOnly,
            hasOwnTopFolder = false,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            fallbackBookFolderName = meta.title,
        )
        assertEquals("Каменистый/Каменистый Артем - Альфа-ноль 11", authorFlatRes.relativePath)
        assertEquals("T:\\toorent_ready\\_AudioBook\\Каменистый\\Каменистый Артем - Альфа-ноль 11", authorFlatRes.windowsFullPath)
    }

    @Test
    fun `torrentPauseStateHelper requires AUTO_MANAGED cleared for real pause and enforces state labels`() {
        // If AUTO_MANAGED is still set alongside PAUSED, libtorrent auto-manage resumes the torrent
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isExplicitlyPaused(
                isPausedFlagSet = true,
                isAutoManagedFlagSet = true,
            ),
        )
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isExplicitlyPaused(
                isPausedFlagSet = true,
                isAutoManagedFlagSet = false,
            ),
        )
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isExplicitlyPaused(
                isPausedFlagSet = false,
                isAutoManagedFlagSet = false,
            ),
        )

        // Manual pause must enforce pause when handle still has AUTO_MANAGED or is not paused
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldEnforcePause(
                isManualPaused = true,
                isPolicyPaused = false,
                isPausedFlagSet = true,
                isAutoManagedFlagSet = true,
            ),
        )
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldEnforcePause(
                isManualPaused = true,
                isPolicyPaused = false,
                isPausedFlagSet = false,
                isAutoManagedFlagSet = false,
            ),
        )
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldEnforcePause(
                isManualPaused = true,
                isPolicyPaused = false,
                isPausedFlagSet = true,
                isAutoManagedFlagSet = false,
            ),
        )

        // Policy pause (e.g. Wi-Fi only / stop seeding) also enforces pause if AUTO_MANAGED is still set
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldEnforcePause(
                isManualPaused = false,
                isPolicyPaused = true,
                isPausedFlagSet = true,
                isAutoManagedFlagSet = true,
            ),
        )

        // State label resolution
        assertEquals(
            com.rubooks.app.data.model.TorrentStateLabel.PAUSED,
            com.rubooks.app.torrent.TorrentPauseStateHelper.resolveStateLabel(
                isTorrentFinished = false,
                allowSeeding = false,
                isManualPaused = true,
                hasMetadata = true,
                isCheckingFiles = false,
            ),
        )
        assertEquals(
            com.rubooks.app.data.model.TorrentStateLabel.COMPLETED,
            com.rubooks.app.torrent.TorrentPauseStateHelper.resolveStateLabel(
                isTorrentFinished = true,
                allowSeeding = false,
                isManualPaused = true,
                hasMetadata = true,
                isCheckingFiles = false,
            ),
        )
        assertEquals(
            com.rubooks.app.data.model.TorrentStateLabel.DOWNLOADING,
            com.rubooks.app.torrent.TorrentPauseStateHelper.resolveStateLabel(
                isTorrentFinished = false,
                allowSeeding = false,
                isManualPaused = false,
                hasMetadata = true,
                isCheckingFiles = false,
            ),
        )

        // SavedTorrentRecord defaults and paused state
        val rec = com.rubooks.app.data.library.SavedTorrentRecord(
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            topicId = "123",
            title = "Книга",
            author = "Автор",
            coverUrl = null,
            magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            savePath = "/tmp/book",
        )
        assertFalse(rec.isPaused)
        assertFalse(rec.firstChapterOnly)
        assertTrue(rec.copy(isPaused = true).isPaused)
    }

    @Test
    fun `firstChapterOnly mode prioritizes only first audio file and auto-pauses without marking book finished`() {
        val names = listOf("cover.jpg", "10.mp3", "2.mp3", "3.mp3", "1.mp3")
        val paths = listOf("Book/cover.jpg", "Book/10.mp3", "Book/2.mp3", "Book/3.mp3", "Book/1.mp3")

        val trialPrio = com.rubooks.app.torrent.TorrentPauseStateHelper.computeFilePrioritySwigValues(
            fileNames = names,
            filePaths = paths,
            firstChapterOnly = true,
        )
        // Natural order of audio: 1.mp3 (idx 4) -> 7, 2.mp3 (idx 2) -> 6; everything else (cover, 10, 3) -> 0 (IGNORE)
        assertEquals(listOf(0, 0, 6, 0, 7), trialPrio.toList())

        val fullPrio = com.rubooks.app.torrent.TorrentPauseStateHelper.computeFilePrioritySwigValues(
            fileNames = names,
            filePaths = paths,
            firstChapterOnly = false,
        )
        // cover=4, 10.mp3=4 (order 3 -> 5), 2.mp3=6 (order 1), 3.mp3=5 (order 2), 1.mp3=7 (order 0)
        assertEquals(listOf(4, 5, 6, 5, 7), fullPrio.toList())

        // Multi-chapter book: while 1st chapter incomplete -> no auto-pause, not finished
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterFirstChapter(
                firstChapterOnly = true,
                audioCount = 15,
                firstAudioComplete = false,
            ),
        )
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isEffectivelyFinished(
                firstChapterOnly = true,
                audioCount = 15,
                recFinished = false,
                statusFinished = true,
            ),
        )

        // Multi-chapter book: when 1st chapter completes -> auto-pause triggers, book still NOT marked finished
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterFirstChapter(
                firstChapterOnly = true,
                audioCount = 15,
                firstAudioComplete = true,
            ),
        )

        // Single-chapter book: no multi-chapter pause needed, can complete normally
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterFirstChapter(
                firstChapterOnly = true,
                audioCount = 1,
                firstAudioComplete = true,
            ),
        )
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isEffectivelyFinished(
                firstChapterOnly = true,
                audioCount = 1,
                recFinished = false,
                statusFinished = true,
            ),
        )

        // TorrentDownloadItem trial paused state
        val tempFile = java.io.File.createTempFile("rubooks_trial_ch1", ".mp3")
        try {
            tempFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val files = listOf(
                com.rubooks.app.data.model.TorrentFileItem(
                    index = 0,
                    name = tempFile.name,
                    relativePath = tempFile.name,
                    absolutePath = tempFile.absolutePath,
                    sizeBytes = 4L,
                    downloadedBytes = 4L,
                    isAudio = true,
                ),
                com.rubooks.app.data.model.TorrentFileItem(
                    index = 1,
                    name = "02.mp3",
                    relativePath = "02.mp3",
                    absolutePath = "/nonexistent/02.mp3",
                    sizeBytes = 1000L,
                    downloadedBytes = 0L,
                    isAudio = true,
                ),
            )
            val pausedTrial = com.rubooks.app.data.model.TorrentDownloadItem(
                infoHash = "abc",
                topicId = "1",
                title = "Test",
                savePath = tempFile.parent ?: "",
                state = com.rubooks.app.data.model.TorrentStateLabel.PAUSED,
                progress = 1f,
                downloadSpeedBytesPerSec = 0L,
                uploadSpeedBytesPerSec = 0L,
                numPeers = 0,
                numSeeds = 0,
                totalBytes = 4L,
                downloadedBytes = 4L,
                files = files,
                firstChapterOnly = true,
            )
            assertTrue(pausedTrial.isFirstChapterTrialPaused)
            assertFalse(pausedTrial.copy(firstChapterOnly = false).isFirstChapterTrialPaused)
            assertFalse(pausedTrial.copy(state = com.rubooks.app.data.model.TorrentStateLabel.DOWNLOADING).isFirstChapterTrialPaused)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `arbitrary chapter selection encodes CSV, computes priorities, and auto-pauses when subset completes`() {
        val names = listOf("cover.jpg", "01.mp3", "02.mp3", "03.mp3", "04.mp3", "05.mp3", "06.mp3")
        val paths = names.map { "Book/$it" }

        // Select "Первые 5" (indices 0..4) out of 6 audio files
        val firstFive = setOf(0, 1, 2, 3, 4)
        val csv = com.rubooks.app.torrent.TorrentPauseStateHelper.encodeSelectedChaptersCsv(firstFive)
        assertEquals("0,1,2,3,4", csv)
        assertEquals(firstFive, com.rubooks.app.torrent.TorrentPauseStateHelper.parseSelectedChaptersCsv(csv))
        assertEquals(
            setOf(0, 1),
            com.rubooks.app.torrent.TorrentPauseStateHelper.resolveSelectedChapters(null, firstChapterOnly = true),
        )

        val prio = com.rubooks.app.torrent.TorrentPauseStateHelper.computeFilePrioritySwigValues(
            fileNames = names,
            filePaths = paths,
            selectedAudioOrderIndices = setOf(0, 3, 4), // chapters 1, 4, 5
        )
        // cover=0, 01.mp3=7 (rank 0), 02.mp3=0, 03.mp3=0, 04.mp3=6 (rank 1), 05.mp3=5 (rank 2), 06.mp3=0
        assertEquals(listOf(0, 7, 0, 0, 6, 5, 0), prio.toList())

        // Not all selected are complete yet
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                selectedAudioOrderIndices = setOf(0, 3, 4),
                audioCount = 6,
                completedAudioOrderIndices = setOf(0, 3),
            ),
        )
        // All selected complete -> auto-pause triggers, book not finished
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                selectedAudioOrderIndices = setOf(0, 3, 4),
                audioCount = 6,
                completedAudioOrderIndices = setOf(0, 3, 4),
            ),
        )
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isEffectivelyFinished(
                selectedAudioOrderIndices = setOf(0, 3, 4),
                audioCount = 6,
                recFinished = false,
                statusFinished = true,
            ),
        )
        // Selecting all 6 chapters -> full book mode, no partial auto-pause
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                selectedAudioOrderIndices = setOf(0, 1, 2, 3, 4, 5),
                audioCount = 6,
                completedAudioOrderIndices = setOf(0, 1, 2, 3, 4, 5),
            ),
        )
        assertTrue(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isEffectivelyFinished(
                selectedAudioOrderIndices = setOf(0, 1, 2, 3, 4, 5),
                audioCount = 6,
                recFinished = false,
                statusFinished = true,
                allAudioComplete = true,
            ),
        )
        // Guard against 350ms async prioritizeFiles window right after switching back to full book
        assertFalse(
            com.rubooks.app.torrent.TorrentPauseStateHelper.isEffectivelyFinished(
                selectedAudioOrderIndices = null,
                audioCount = 60,
                recFinished = false,
                statusFinished = true,
                allAudioComplete = false,
            ),
        )
    }

    @Test
    fun `torrentServicePolicy keeps foreground service alive for downloading metadata checking and seeding`() {
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.DOWNLOADING))
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.METADATA))
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.CHECKING))
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.SEEDING))
        assertFalse(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.PAUSED))
        assertFalse(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.COMPLETED))
        assertFalse(com.rubooks.app.torrent.TorrentServicePolicy.isActiveForForeground(com.rubooks.app.data.model.TorrentStateLabel.ERROR))

        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isDownloadingState(com.rubooks.app.data.model.TorrentStateLabel.DOWNLOADING))
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isDownloadingState(com.rubooks.app.data.model.TorrentStateLabel.METADATA))
        assertTrue(com.rubooks.app.torrent.TorrentServicePolicy.isDownloadingState(com.rubooks.app.data.model.TorrentStateLabel.CHECKING))
        assertFalse(com.rubooks.app.torrent.TorrentServicePolicy.isDownloadingState(com.rubooks.app.data.model.TorrentStateLabel.SEEDING))
    }

    @Test
    fun `libraryScanner resolveUniqueBookId prevents duplicate topicId keys across multiple folders`() {
        val seen = HashSet<String>()
        val first = com.rubooks.app.data.library.LibraryScanner.resolveUniqueBookId(
            explicitTopicId = "4910607",
            folderPath = "/storage/emulated/0/Download/RuBooks/4910607_Book/Part1",
            seenBookIds = seen,
        )
        val second = com.rubooks.app.data.library.LibraryScanner.resolveUniqueBookId(
            explicitTopicId = "4910607",
            folderPath = "/storage/emulated/0/Download/RuBooks/4910607_Book/Part2",
            seenBookIds = seen,
        )
        assertEquals("4910607", first)
        assertEquals("/storage/emulated/0/Download/RuBooks/4910607_Book/Part2", second)
        assertTrue(first != second)
    }

    @Test
    fun `playbackProgressMigrationHelper computes progress fraction and restores reset record from backup`() {
        val unstarted = BookProgressRecord(
            bookId = "6851951",
            title = "Акунин Борис - Два Дао",
            author = "Акунин",
            folderPath = "/storage/emulated/0/Audiobooks/DvaDao",
            coverPath = null,
            lastChapterIndex = 0,
            lastPositionMs = 0L,
            totalChapters = 31,
            updatedAtMs = 2000L,
        )
        val backup = unstarted.copy(
            lastChapterIndex = 11,
            lastPositionMs = 2_079_491L,
            updatedAtMs = 1000L,
        )
        assertEquals(0f, PlaybackProgressMigrationHelper.computeProgressFraction(null), 0.0001f)
        assertEquals(0f, PlaybackProgressMigrationHelper.computeProgressFraction(unstarted), 0.0001f)
        val frac = PlaybackProgressMigrationHelper.computeProgressFraction(backup)
        assertTrue(frac in 0.35f..0.45f)

        // Backup is older by timestamp, but current was reset to 0 -> must restore!
        assertTrue(PlaybackProgressMigrationHelper.shouldRestoreBackupRecord(unstarted, backup))
        // If current already has real progress and is newer -> do not overwrite with older backup
        val currentReal = unstarted.copy(lastChapterIndex = 15, lastPositionMs = 120_000L, updatedAtMs = 3000L)
        assertFalse(PlaybackProgressMigrationHelper.shouldRestoreBackupRecord(currentReal, backup))

        assertTrue(PlaybackProgressMigrationHelper.isSignificantPositionJump(11, 2_079_491L, 0, 0L))
        assertTrue(PlaybackProgressMigrationHelper.isSignificantPositionJump(5, 300_000L, 5, 100_000L))
        assertFalse(PlaybackProgressMigrationHelper.isSignificantPositionJump(5, 300_000L, 5, 310_000L))
        assertFalse(PlaybackProgressMigrationHelper.isSignificantPositionJump(0, 5_000L, 0, 0L))
    }

    @Test
    fun `filterHistoryByMonths filters records by 1 3 6 months and keeps all for 0`() {
        val now = 1_760_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L
        fun rec(id: String, daysAgo: Long) = BookProgressRecord(
            bookId = id,
            title = id,
            author = "",
            folderPath = "",
            coverPath = null,
            lastChapterIndex = 1,
            lastPositionMs = 10_000L,
            totalChapters = 10,
            updatedAtMs = now - daysAgo * dayMs,
        )
        val items = listOf(
            rec("recent", 10),
            rec("twoMonths", 65),
            rec("fiveMonths", 140),
            rec("oldYear", 300),
        )
        assertEquals(listOf("recent", "twoMonths", "fiveMonths", "oldYear"), com.rubooks.app.ui.screens.settings.filterHistoryByMonths(items, 0, now).map { it.bookId })
        assertEquals(listOf("recent"), com.rubooks.app.ui.screens.settings.filterHistoryByMonths(items, 1, now).map { it.bookId })
        assertEquals(listOf("recent", "twoMonths"), com.rubooks.app.ui.screens.settings.filterHistoryByMonths(items, 3, now).map { it.bookId })
        assertEquals(listOf("recent", "twoMonths", "fiveMonths"), com.rubooks.app.ui.screens.settings.filterHistoryByMonths(items, 6, now).map { it.bookId })
    }

    @Test
    fun `catalogAlertMatcher matches author performer and genre case-insensitively with yo normalization`() {
        val rules = listOf(
            com.rubooks.app.data.model.CatalogAlertRule("1", com.rubooks.app.data.model.CatalogAlertRuleType.AUTHOR, "Аксёнов"),
            com.rubooks.app.data.model.CatalogAlertRule("2", com.rubooks.app.data.model.CatalogAlertRuleType.PERFORMER, "Олег Троицкий"),
            com.rubooks.app.data.model.CatalogAlertRule("3", com.rubooks.app.data.model.CatalogAlertRuleType.GENRE, "Фантастика", enabled = false),
        )
        assertEquals(
            "Автор: Аксёнов",
            com.rubooks.app.data.model.CatalogAlertMatcher.findMatchingRuleLabel(
                rules = rules,
                author = "Василий Аксенов",
                performer = "",
                category = "",
                genres = "",
            ),
        )
        assertEquals(
            "Чтец: Олег Троицкий",
            com.rubooks.app.data.model.CatalogAlertMatcher.findMatchingRuleLabel(
                rules = rules,
                author = "Глебов Макс",
                performer = "Олег Троицкий",
                category = "[Аудио] Российская фантастика",
                genres = "Фантастика",
            ),
        )
        // Disabled genre rule must not match
        assertEquals(
            null,
            com.rubooks.app.data.model.CatalogAlertMatcher.findMatchingRuleLabel(
                rules = rules,
                author = "Другой автор",
                performer = "Другой чтец",
                category = "[Аудио] Фантастика",
                genres = "Фантастика",
            ),
        )
    }

    @Test
    fun `smbWatchClient buildPoolKey differentiates password changes without leaking plaintext`() {
        val base = SmbWatchConfig(
            host = "192.168.1.30",
            share = "Audiobooks",
            username = "reader",
            password = "super_secret_password_1",
        )
        val rotated = base.copy(password = "super_secret_password_2")
        val anon = base.copy(anonymous = true)

        val keyBase = SmbWatchClient.buildPoolKey(base)
        val keyRotated = SmbWatchClient.buildPoolKey(rotated)
        val keyAnon = SmbWatchClient.buildPoolKey(anon)

        assertTrue(keyBase != keyRotated)
        assertTrue(keyBase != keyAnon)
        assertFalse(keyBase.contains("super_secret_password_1"))
        assertFalse(keyRotated.contains("super_secret_password_2"))
    }

    @Test
    fun `bcSecurityProvider initializes all SMB2 SMB3 and NTLM cryptographic primitives`() {
        val provider = com.hierynomus.security.bc.BCSecurityProvider()
        assertNotNull(provider.getDigest("MD4"))
        assertNotNull(provider.getDigest("MD5"))
        assertNotNull(provider.getDigest("SHA256"))
        assertNotNull(provider.getDigest("SHA-512"))
        assertNotNull(provider.getMac("HMACMD5"))
        assertNotNull(provider.getMac("HMACSHA256"))
        assertNotNull(provider.getMac("AESCMAC"))
        assertNotNull(provider.getCipher("DES/ECB/NoPadding"))
        assertNotNull(provider.getCipher("RC4"))
        assertNotNull(provider.getAEADBlockCipher("AES/GCM/NoPadding"))
        assertNotNull(provider.getAEADBlockCipher("AES/CCM/NoPadding"))
    }

    @Test
    fun `bookProgressHelper shouldPersistPeriodically triggers once every 5s wall-clock regardless of speed`() {
        assertFalse(BookProgressHelper.shouldPersistPeriodically(isPlaying = false, nowElapsedMs = 10_000L, lastPersistedElapsedMs = 0L))
        assertFalse(BookProgressHelper.shouldPersistPeriodically(isPlaying = true, nowElapsedMs = 4_900L, lastPersistedElapsedMs = 0L))
        assertTrue(BookProgressHelper.shouldPersistPeriodically(isPlaying = true, nowElapsedMs = 5_000L, lastPersistedElapsedMs = 0L))
        // 500ms later within the same second window -> must NOT fire a duplicate DB write
        assertFalse(BookProgressHelper.shouldPersistPeriodically(isPlaying = true, nowElapsedMs = 5_500L, lastPersistedElapsedMs = 5_000L))
        // Next 5s elapsed window fires reliably even if audio speed is 1.75x or 2.0x
        assertTrue(BookProgressHelper.shouldPersistPeriodically(isPlaying = true, nowElapsedMs = 10_050L, lastPersistedElapsedMs = 5_000L))
    }

    @Test
    fun `resolveManagedServerSmbConfig falls back to primary username when smbUsername is blank`() = runTest {
        val repo = newTestSettingsRepository()
        val rawProfile = com.rubooks.app.data.torrents.ManagedServerProfile(
            id = "tsm_1",
            name = "NAS",
            host = "192.168.1.30",
            username = "main_admin",
            smbShareUnc = "\\\\192.168.1.30\\Audiobooks",
            smbUsername = "",
        )
        val cfg = repo.resolveManagedServerSmbConfig(rawProfile)
        assertNotNull(cfg)
        assertEquals("main_admin", cfg?.username)
    }

    @Test
    fun `catalog schema v2 zlib inflate and deflate roundtrip preserves cyrillic descriptions`() {
        val sample = "**Издательство:** Союз\n\nКлассический роман Аркадия и Бориса Стругацких «Пикник на обочине».\n• Глава 01 (12:34)\n• Глава 02 (15:10)"
        val compressed = CatalogRepository.deflateZlibUtf8(sample)
        assertTrue(compressed.isNotEmpty())
        assertTrue(compressed.size < sample.toByteArray(Charsets.UTF_8).size)
        assertEquals(sample, CatalogRepository.inflateZlibUtf8(compressed))
        assertEquals("", CatalogRepository.inflateZlibUtf8(null))
        assertEquals("", CatalogRepository.inflateZlibUtf8(ByteArray(0)))
    }

    @Test
    fun `watchFolderExporter ensureMagnetDisplayName appends dn only when absent`() {
        val stripped = "magnet:?xt=urn:btih:0123456789ABCDEF0123456789ABCDEF01234567&tr=http%3A%2F%2Fbt2.t-ru.org%2Fann"
        val withDn = com.rubooks.app.data.torrent.WatchFolderExporter.ensureMagnetDisplayName(
            stripped,
            "Лем Станислав - Солярис",
        )
        assertTrue(withDn.startsWith("$stripped&dn="))
        assertFalse(withDn.contains("+"))
        // Calling twice must be idempotent
        assertEquals(withDn, com.rubooks.app.data.torrent.WatchFolderExporter.ensureMagnetDisplayName(withDn, "Другое имя"))
    }

    @Test
    fun `bookFolderMatcher fast char tokenizer handles brackets yo and 4-digit years`() {
        val tokens = com.rubooks.app.data.torrent.BookFolderMatcher.tokenize(
            "Аксёнов Василий - Остров Крым [Иван Литвинов, 2023, 128 kbps, MP3] Часть 1",
        )
        assertTrue("аксенов" in tokens)
        assertTrue("василий" in tokens)
        assertTrue("остров" in tokens)
        assertTrue("крым" in tokens)
        assertFalse("2023" in tokens)
        assertFalse("mp3" in tokens)
        assertFalse("часть" in tokens)
        assertFalse("литвинов" in tokens)
    }

    @Test
    fun `remoteCatalogReleaseInfo smart 1-click comparison detects schema v2 base and covers updates`() {
        assertEquals(
            com.rubooks.app.data.model.CatalogMirrorMode.LOCAL_SMB,
            com.rubooks.app.data.model.CatalogMirrorMode.fromId("smb"),
        )
        val localV1 = com.rubooks.app.data.model.CatalogStats(
            dbPath = "/data/user/0/com.rubooks.app/files/catalog/rubooks_catalog.db",
            totalBooks = 104073,
            coversDbCount = 75937,
            coversMaxPx = 240,
            builtAt = "2026-12-02T04:29:23Z",
            coversBuiltAt = "2026-12-02T04:22:37Z",
            baseEpoch = "2026-12",
            schemaVersion = 1,
        )
        val remoteSmbV2 = com.rubooks.app.data.model.RemoteCatalogReleaseInfo(
            tagName = "SMB (server)",
            catalogUrl = "smb-release://0\\RuBooks\\releases\\rubooks_catalog.db",
            catalogSizeBytes = 303_357_952L,
            coversUrl = "smb-release://0\\RuBooks\\releases\\covers.db",
            coversSizeBytes = 383_270_912L,
            baseEpoch = "2026-12",
            remoteSchemaVersion = 2,
            remoteCatalogBuiltAt = "2026-12-06T12:07:27Z",
            remoteCoversBuiltAt = "2026-12-02T04:22:37Z",
            mirrorSourceLabel = "SMB Wi‑Fi",
        )
        // Base is newer (schema 2 > 1 and newer builtAt), while standard covers match -> only catalog downloads!
        assertTrue(remoteSmbV2.isNewerBaseThan(localV1))
        assertFalse(remoteSmbV2.isNewerCoversThan(localV1, com.rubooks.app.data.model.CoversQualityPreset.STANDARD))

        // Once catalog is updated to v2, neither base nor covers need re-downloading
        val localV2 = localV1.copy(schemaVersion = 2, builtAt = "2026-12-06T12:07:27Z")
        assertFalse(remoteSmbV2.isNewerBaseThan(localV2))
        assertFalse(remoteSmbV2.isNewerCoversThan(localV2, com.rubooks.app.data.model.CoversQualityPreset.STANDARD))

        // When covers.db gets re-packaged/optimized with a newer timestamp -> 1-click updates covers!
        val remoteNewCovers = remoteSmbV2.copy(remoteCoversBuiltAt = "2026-12-07T08:00:00Z")
        assertFalse(remoteNewCovers.isNewerBaseThan(localV2))
        assertTrue(remoteNewCovers.isNewerCoversThan(localV2, com.rubooks.app.data.model.CoversQualityPreset.STANDARD))
    }

    @Test
    fun `deduplicateHistoryRecords collapses multi-server SMB variants and bracketed performer titles`() {
        val homeRawFolder = com.rubooks.app.data.library.BookProgressRecord(
            bookId = "smb:Audiobook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            title = "Крауч Блейк - Возвращение [Максим Гамаюнов]",
            author = "Крауч",
            folderPath = "Audiobook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            coverPath = null,
            lastChapterIndex = 30,
            lastPositionMs = 5_555_428L,
            totalChapters = 36,
            updatedAtMs = 1_798_388_684_176L,
        )
        val homeManaged = com.rubooks.app.data.library.BookProgressRecord(
            bookId = "smb:tsm_2362cf9b:Audiobook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            title = "Крауч Блейк - Возвращение",
            author = "Крауч",
            folderPath = "Audiobook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            coverPath = "/cache/cover.webp",
            lastChapterIndex = 32,
            lastPositionMs = 621_959L,
            totalChapters = 36,
            updatedAtMs = 1_798_389_931_070L,
        )
        val phoneLatest = com.rubooks.app.data.library.BookProgressRecord(
            bookId = "smb:_AudioBook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            title = "Крауч Блейк - Возвращение [Максим Гамаюнов]",
            author = "Крауч",
            folderPath = "_AudioBook\\Крауч\\Крауч Блейк - Возвращение [Максим Гамаюнов]",
            coverPath = null,
            lastChapterIndex = 32,
            lastPositionMs = 9_139_598L,
            totalChapters = 36,
            updatedAtMs = 1_798_404_387_356L,
        )
        val otherBook = com.rubooks.app.data.library.BookProgressRecord(
            bookId = "6933092",
            title = "Флетчер Том и др. - Сборник \"Глубина\" №76 \"Хоррор\"",
            author = "Флетчер Том, Братья Гримм, По Эдгар Аллан и др.",
            folderPath = "",
            coverPath = null,
            lastChapterIndex = 3,
            lastPositionMs = 102_115L,
            totalChapters = 14,
            updatedAtMs = 1_798_122_739_173L,
        )

        assertTrue(com.rubooks.app.data.library.PlaybackProgressMigrationHelper.areSameBook(homeRawFolder, homeManaged))
        assertTrue(com.rubooks.app.data.library.PlaybackProgressMigrationHelper.areSameBook(homeRawFolder, phoneLatest))
        assertTrue(com.rubooks.app.data.library.PlaybackProgressMigrationHelper.areSameBook(homeManaged, phoneLatest))
        assertFalse(com.rubooks.app.data.library.PlaybackProgressMigrationHelper.areSameBook(phoneLatest, otherBook))

        val deduped = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.deduplicateHistoryRecords(
            listOf(homeRawFolder, homeManaged, phoneLatest, otherBook),
        )
        assertEquals(2, deduped.size)
        val top = deduped.first()
        assertEquals("Крауч Блейк - Возвращение", top.title)
        assertEquals("/cache/cover.webp", top.coverPath)
        assertEquals(32, top.lastChapterIndex)
        assertEquals(9_139_598L, top.lastPositionMs)
        assertEquals(1_798_404_387_356L, top.updatedAtMs)
    }

    @Test
    fun `estimateChapterDurationMs returns exact for active or probed chapters and bitrate estimate for SMB`() {
        val chapters = listOf(
            com.rubooks.app.data.model.LocalChapter(0, "Глава 1", "rubooks-smb://1", sizeBytes = 10_000_000L),
            com.rubooks.app.data.model.LocalChapter(1, "Глава 2", "rubooks-smb://2", sizeBytes = 20_000_000L),
            com.rubooks.app.data.model.LocalChapter(2, "Глава 3", "/local/ch3.mp3", sizeBytes = 5_000_000L),
        )
        val (activeDur, activeExact) = BookProgressHelper.estimateChapterDurationMs(
            chapter = chapters[1],
            chapterIndex = 1,
            chapters = chapters,
            currentIndex = 1,
            currentDurationMs = 1_200_000L,
        )
        assertEquals(1_200_000L, activeDur)
        assertTrue(activeExact)

        val (estDur, estExact) = BookProgressHelper.estimateChapterDurationMs(
            chapter = chapters[0],
            chapterIndex = 0,
            chapters = chapters,
            currentIndex = 1,
            currentDurationMs = 1_200_000L,
        )
        assertEquals(600_000L, estDur)
        assertFalse(estExact)

        val (probedDur, probedExact) = BookProgressHelper.estimateChapterDurationMs(
            chapter = chapters[2],
            chapterIndex = 2,
            chapters = chapters,
            currentIndex = 1,
            currentDurationMs = 1_200_000L,
            exactDurationsMs = mapOf(2 to 312_000L),
        )
        assertEquals(312_000L, probedDur)
        assertTrue(probedExact)
    }
}
