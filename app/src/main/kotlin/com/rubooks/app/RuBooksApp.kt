package com.rubooks.app

import android.app.Application
import coil3.ImageLoader
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.CatalogUpdater
import com.rubooks.app.data.catalog.CoversDbFetcher
import com.rubooks.app.data.catalog.CoversDbKeyer
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.LibraryScanner
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.torrent.HomeServerManager
import com.rubooks.app.data.torrent.SeederChecker
import com.rubooks.app.data.torrent.SmbCoverFetcher
import com.rubooks.app.data.torrent.SmbCoverKeyer
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.data.torrent.WatchFolderExporter
import com.rubooks.app.player.AudioPlayerController
import com.rubooks.app.torrent.TorrentEngine

class AppContainer(application: Application) {
    val settingsRepository = SettingsRepository(application)
    val catalogRepository = CatalogRepository(application)
    val catalogUpdater = CatalogUpdater(catalogRepository)
    val userDatabase = UserDatabase(application)
    val smbWatchClient = SmbWatchClient()
    val imageLoader = ImageLoader.Builder(application)
        .components {
            add(CoversDbKeyer())
            add(CoversDbFetcher.Factory(catalogRepository))
            add(SmbCoverKeyer())
            add(SmbCoverFetcher.Factory(application, settingsRepository, smbWatchClient))
        }
        .build()
    val torrentEngine = TorrentEngine(application, catalogRepository, userDatabase, settingsRepository)
    val seederChecker = SeederChecker { hashHex -> torrentEngine.findDhtPeersCount(hashHex) }
    val watchFolderExporter = WatchFolderExporter(application, settingsRepository, smbWatchClient, userDatabase, torrentEngine)
    val homeServerManager = HomeServerManager(
        application,
        settingsRepository,
        catalogRepository,
        userDatabase,
        smbWatchClient,
    )
    val libraryScanner = LibraryScanner(application, catalogRepository, userDatabase)
    val playerController = AudioPlayerController(
        context = application,
        userDatabase = userDatabase,
        smbWatchClient = smbWatchClient,
        smbCoverLookup = { folderRelPath, sourceId ->
            val cfg = settingsRepository.resolveSmbConfigBySourceId(sourceId) ?: return@AudioPlayerController null
            smbWatchClient.findCoverInRemoteFolder(cfg, folderRelPath)?.let {
                com.rubooks.app.data.model.SmbCoverKey(it, sourceId)
            }
        },
    )
}

class RuBooksApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppDebugLog.init(this)
        container = AppContainer(this)
    }
}
