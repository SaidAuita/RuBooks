package com.rubooks.app

import android.app.Application
import coil3.ImageLoader
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.CatalogUpdater
import com.rubooks.app.data.catalog.CoversDbFetcher
import com.rubooks.app.data.catalog.CoversDbKeyer
import com.rubooks.app.data.catalog.LlmDescriptionFormatter
import com.rubooks.app.data.library.LibraryScanner
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.torrent.HomeServerManager
import com.rubooks.app.data.torrent.SeederChecker
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.data.torrent.WatchFolderExporter
import com.rubooks.app.player.AudioPlayerController
import com.rubooks.app.torrent.TorrentEngine

class AppContainer(application: Application) {
    val settingsRepository = SettingsRepository(application)
    val catalogRepository = CatalogRepository(application)
    val catalogUpdater = CatalogUpdater(catalogRepository)
    val imageLoader = ImageLoader.Builder(application)
        .components {
            add(CoversDbKeyer())
            add(CoversDbFetcher.Factory(catalogRepository))
        }
        .build()
    val userDatabase = UserDatabase(application)
    val llmFormatter = LlmDescriptionFormatter()
    val seederChecker = SeederChecker()
    val smbWatchClient = SmbWatchClient()
    val torrentEngine = TorrentEngine(application, catalogRepository, userDatabase, settingsRepository)
    val watchFolderExporter = WatchFolderExporter(application, settingsRepository, smbWatchClient, userDatabase, torrentEngine)
    val homeServerManager = HomeServerManager(
        application,
        settingsRepository,
        catalogRepository,
        userDatabase,
        smbWatchClient,
    )
    val libraryScanner = LibraryScanner(application, catalogRepository, userDatabase)
    val playerController = AudioPlayerController(application, userDatabase)
}

class RuBooksApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
