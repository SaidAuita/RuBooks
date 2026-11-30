package com.rubooks.app

import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.DescriptionSpanStyle
import com.rubooks.app.data.catalog.RichDescriptionParser
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrent.BookFolderMatcher
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.player.BookProgressHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }

    @Test
    fun `seederFreshnessHelper picks latest between DB and user check and respects ttl`() {
        val dbTs = SeederFreshnessHelper.parseIsoTimestampMs("2026-11-29T12:00:00Z")
        assertTrue(dbTs > 0L)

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
    }
}
