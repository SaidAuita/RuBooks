package com.rubooks.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.rubooks.app.data.model.BookRatingLookup
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingResolver
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.BookRatingsLlmExporter
import com.rubooks.app.data.model.CatalogBookExportEnrichment
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.settings.InMemoryServerSecretStore
import com.rubooks.app.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

class BookRatingsUnitTest {
    private val testJson = Json { ignoreUnknownKeys = true }

    private class SimplePrefsStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val mutex = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }

    @Test
    fun settingsBackupRoundTripPreservesBookRatingsAndShowFlag() = runBlocking {
        val repoSource = SettingsRepository(
            store = SimplePrefsStore(),
            secretStore = InMemoryServerSecretStore(),
            defaultDownloadPathProvider = { "/storage/emulated/0/Audiobooks" },
            defaultWatchPathProvider = { "/storage/emulated/0/Watch" },
            existingLocalDataChecker = { true },
        )
        repoSource.setShowBookRatings(false)
        val ratings = listOf(
            BookRatingRecord(
                ratingKey = "topic:777",
                topicId = "777",
                rating = 5,
                title = "Пикник на обочине",
                author = "Стругацкие",
                listenedAtMs = 1_765_500_000_000L,
                ratedAtMs = 1_765_500_100_000L,
                updatedAtMs = 1_765_500_100_000L,
            ),
        )
        val exportedJson = repoSource.exportSettingsToJson(
            appVersionName = "1.90",
            appVersionCode = 190,
            bookRatings = ratings,
        )

        val repoTarget = SettingsRepository(
            store = SimplePrefsStore(),
            secretStore = InMemoryServerSecretStore(),
            defaultDownloadPathProvider = { "/storage/emulated/0/Audiobooks" },
            defaultWatchPathProvider = { "/storage/emulated/0/Watch" },
            existingLocalDataChecker = { false },
        )
        val summary = repoTarget.importSettingsFromJson(exportedJson).getOrThrow()
        assertFalse(repoTarget.getSnapshot().showBookRatings)
        assertEquals(1, summary.ratingsCount)
        assertEquals("777", summary.bookRatings.first().topicId)
        assertEquals(5, summary.bookRatings.first().rating)
        assertEquals(1_765_500_000_000L, summary.bookRatings.first().listenedAtMs)
    }

    @Test
    fun resolverAndLookupMatchAcrossCatalogLocalAndSmbBooks() {
        val ratedInCatalog = BookRatingRecord(
            ratingKey = "topic:554433",
            topicId = "554433",
            rating = 5,
            title = "Понедельник начинается в субботу",
            author = "Стругацкие Аркадий и Борис",
            performer = "Клюквин Александр",
            genres = "Фантастика",
            listenedAtMs = 1_765_000_000_000L,
            ratedAtMs = 1_765_100_000_000L,
            updatedAtMs = 1_765_100_000_000L,
        )
        val ratedOfflineOnly = BookRatingRecord(
            ratingKey = BookRatingResolver.buildKey(null, "Пелевин Виктор", "Generation «П»"),
            topicId = null,
            rating = 4,
            title = "Generation «П»",
            author = "Пелевин Виктор",
            updatedAtMs = 1_765_200_000_000L,
        )

        val lookup = BookRatingLookup(listOf(ratedInCatalog, ratedOfflineOnly))

        // 1. Exact topicId match
        val byTopic = lookup.resolve(topicId = "554433", author = "", title = "Другое имя папки")
        assertNotNull(byTopic)
        assertEquals(5, byTopic?.rating)

        // 2. Unlinked SMB folder with combined "Author - Title" name and no matchedTopicId
        val unlinkedSmb = RemoteServerBook(
            name = "Стругацкие Аркадий и Борис - Понедельник начинается в субботу",
            relativePath = "Стругацкие/Понедельник начинается в субботу",
            isDirectory = true,
            totalSizeBytes = 100_000_000L,
            files = emptyList(),
            matchedTopicId = null,
        )
        val resolvedSmb = lookup.resolve(BookRatingTarget.fromRemoteBook(unlinkedSmb))
        assertNotNull(resolvedSmb)
        assertEquals(5, resolvedSmb?.rating)

        // 3. Local book without topicId matched by normalized author + title (ignoring quotes/punctuation/ё)
        val localPelevin = LocalBook(
            id = "local_abc123",
            title = "generation П",
            author = "Пелевин Виктор",
            folderPath = "/storage/emulated/0/Audiobooks/Pelevin",
            chapters = emptyList(),
            lastChapterIndex = 2,
            lastPositionMs = 45_000L,
            updatedAtMs = 1_765_300_000_000L,
        )
        val targetLocal = BookRatingTarget.fromLocalBook(localPelevin)
        assertEquals(1_765_300_000_000L, targetLocal.suggestedListenedAtMs)
        val resolvedLocal = lookup.resolve(targetLocal)
        assertNotNull(resolvedLocal)
        assertEquals(4, resolvedLocal?.rating)

        // 4. Unknown book stays unrated
        assertNull(lookup.resolve(topicId = "999999", author = "Неизвестный", title = "Чужая книга"))
    }

    @Test
    fun llmExporterProducesCompactMarkdownAndValidGzipJsonWithListenedDate() {
        val records = listOf(
            BookRatingRecord(
                ratingKey = "topic:101",
                topicId = "101",
                rating = 5,
                title = "Задача трёх тел",
                author = "Лю Цысинь",
                performer = "Игорь Князев",
                genres = "Научная фантастика",
                series = "Память о прошлом Земли #1",
                listenedAtMs = 1_765_584_000_000L,
                ratedAtMs = 1_765_584_000_000L,
                updatedAtMs = 1_765_584_000_000L,
            ),
            BookRatingRecord(
                ratingKey = "topic:202",
                topicId = "202",
                rating = 2,
                title = "Скучный роман",
                author = "Тестовый Автор",
                genres = "Бытовая проза",
                listenedAtMs = 0L,
                ratedAtMs = 1_765_500_000_000L,
                updatedAtMs = 1_765_500_000_000L,
            ),
        )
        val enrichments = mapOf(
            "101" to CatalogBookExportEnrichment(
                topicId = "101",
                rawDescription = """
                    Год выпуска: 2020
                    Исполнитель: Игорь Князев
                    Аудио кодек: MP3
                    Битрейт: 128 kbps
                    Описание: В разгар Культурной революции секретный военный проект посылает сигналы в космос, и инопланетная цивилизация на грани гибели перехватывает их.
                """.trimIndent(),
            ),
        )

        val mdText = BookRatingsLlmExporter.buildExportBytes(
            format = BookRatingsExportFormat.MARKDOWN,
            records = records,
            enrichments = enrichments,
            nowMs = 1_765_584_000_000L,
        ).toString(Charsets.UTF_8)

        assertTrue(mdText.contains("## Оценка 5★ (1)"))
        assertTrue(mdText.contains("Лю Цысинь — Задача трёх тел"))
        assertTrue(mdText.contains("прослушано:"))
        assertTrue(mdText.contains("секретный военный проект"))
        assertTrue(!mdText.contains("128 kbps"))

        val gzBytes = BookRatingsLlmExporter.buildExportBytes(
            format = BookRatingsExportFormat.JSON_GZIP,
            records = records,
            enrichments = enrichments,
            nowMs = 1_765_584_000_000L,
        )
        assertTrue(gzBytes.isNotEmpty())
        val unpackedJson = GZIPInputStream(ByteArrayInputStream(gzBytes)).use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        val decoded = testJson.decodeFromString<com.rubooks.app.data.model.LlmTasteExportPayload>(unpackedJson)
        assertEquals(2, decoded.profile.totalRated)
        assertEquals(5, decoded.books.first().rating)
        assertTrue(decoded.books.first().listenedDate.isNotBlank())
        assertTrue(decoded.books.first().summary.contains("секретный военный проект"))
    }
}
