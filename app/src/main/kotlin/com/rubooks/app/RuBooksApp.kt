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
import com.rubooks.app.data.torrents.QBittorrentAdapter
import com.rubooks.app.data.torrents.SynologyDownloadStationAdapter
import com.rubooks.app.data.torrents.TorrentClientAdapter
import com.rubooks.app.data.torrents.TorrentClientType
import com.rubooks.app.data.torrents.TorrentStorageManager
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

    val qBittorrentAdapter = QBittorrentAdapter()
    val synologyDownloadStationAdapter = SynologyDownloadStationAdapter { profile, destination ->
        val parsed = com.rubooks.app.data.settings.SmbWatchConfig.parsePath(profile.smbShareUnc) ?: return@SynologyDownloadStationAdapter false
        val pwd = settingsRepository.getManagedServerSmbPassword(profile.id)
        val cfg = com.rubooks.app.data.settings.SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = profile.smbUsername,
            password = pwd,
            domain = profile.smbDomain,
            anonymous = profile.smbAnonymous,
        )
        val subRel = destination.trim().trim('/').substringAfter(parsed.second, "").trim('/')
        smbWatchClient.ensureDirectory(cfg, subRel)
    }

    fun torrentClientAdapter(type: TorrentClientType): TorrentClientAdapter? = when (type) {
        TorrentClientType.QBITTORRENT -> qBittorrentAdapter
        TorrentClientType.SYNOLOGY_DOWNLOAD_STATION -> synologyDownloadStationAdapter
        TorrentClientType.TRANSMISSION -> null
    }

    val torrentStorageManager = TorrentStorageManager(
        settingsRepository = settingsRepository,
        catalogRepository = catalogRepository,
        userDatabase = userDatabase,
        smbWatchClient = smbWatchClient,
        torrentEngine = torrentEngine,
        adapterProvider = ::torrentClientAdapter,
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
