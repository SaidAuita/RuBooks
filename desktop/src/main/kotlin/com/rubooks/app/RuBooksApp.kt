package com.rubooks.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import com.rubooks.app.data.catalog.AppUpdater
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.catalog.CatalogUpdater
import com.rubooks.app.data.catalog.CoversDbFetcher
import com.rubooks.app.data.catalog.CoversDbKeyer
import com.rubooks.app.data.catalog.NetworkCoverFetcher
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.EmbeddedCoverExtractor
import com.rubooks.app.data.library.LibraryScanner
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.SmbCoverKey
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.HomeServerManager
import com.rubooks.app.data.torrent.SeederChecker
import com.rubooks.app.data.torrent.SmbCoverFetcher
import com.rubooks.app.data.torrent.SmbCoverKeyer
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.data.torrent.WatchFolderExporter
import com.rubooks.app.data.torrents.BookToServerUploader
import com.rubooks.app.data.torrents.QBittorrentAdapter
import com.rubooks.app.data.torrents.RemoteTorrentLinker
import com.rubooks.app.data.torrents.SynologyDownloadStationAdapter
import com.rubooks.app.data.torrents.TorrentClientAdapter
import com.rubooks.app.data.torrents.TorrentClientType
import com.rubooks.app.data.torrents.TorrentStorageManager
import com.rubooks.app.desktop.DesktopContextHolder
import com.rubooks.app.player.AudioPlayerController
import com.rubooks.app.torrent.TorrentEngine

class AppContainer(application: Application) {
    val settingsRepository = SettingsRepository(application)
    val catalogRepository = CatalogRepository(application)
    val smbWatchClient = SmbWatchClient()
    val catalogUpdater = CatalogUpdater(catalogRepository, smbWatchClient, settingsRepository, application)
    val appUpdater = AppUpdater(application)
    val userDatabase = UserDatabase(application)
    val historySyncManager = com.rubooks.app.data.sync.HistorySyncManager(
        settingsRepository = settingsRepository,
        userDatabase = userDatabase,
        smbWatchClient = smbWatchClient,
    )
    val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
        .components {
            add(CoversDbKeyer(catalogRepository))
            add(CoversDbFetcher.Factory(catalogRepository))
            add(SmbCoverKeyer())
            add(SmbCoverFetcher.Factory(application, settingsRepository, smbWatchClient))
            add(NetworkCoverFetcher.Factory(settingsRepository))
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
        settingsRepository = settingsRepository,
        smbCoverLookup = { folderRelPath, sourceId ->
            val cfg = settingsRepository.resolveSmbConfigBySourceId(sourceId) ?: return@AudioPlayerController null
            smbWatchClient.findCoverInRemoteFolder(cfg, folderRelPath)?.let {
                SmbCoverKey(it, sourceId)
            }
        },
        catalogBookLookup = { localBook ->
            val firstAudio = localBook.chapters.firstOrNull()?.filePath
            val isSmb = !firstAudio.isNullOrBlank() && SmbStreamUri.isSmbUri(firstAudio)
            val effectiveFolder = if (isSmb) {
                val smbFileDir = SmbStreamUri.parseRelativePath(firstAudio)
                    ?.replace('/', '\\')
                    ?.substringBeforeLast('\\', "")
                    .orEmpty()
                if (smbFileDir.length > localBook.folderPath.length) smbFileDir else localBook.folderPath
            } else {
                localBook.folderPath
            }
            localBook.matchedTopicId?.takeIf { it.isNotBlank() }?.let { tid ->
                catalogRepository.getBookById(tid)
            } ?: catalogRepository.findBestMatchForLocalBook(
                title = localBook.title,
                author = localBook.author,
                folderPath = effectiveFolder,
            ) ?: if (!isSmb && !firstAudio.isNullOrBlank()) {
                val (tagAuthor, tagAlbum) = EmbeddedCoverExtractor.readAudioMetadataHint(firstAudio)
                if (tagAuthor.isNotBlank() || tagAlbum.isNotBlank()) {
                    catalogRepository.findBestMatchForLocalBook(
                        title = tagAlbum.ifBlank { localBook.title },
                        author = tagAuthor.ifBlank { localBook.author },
                        folderPath = effectiveFolder,
                    )
                } else {
                    null
                }
            } else {
                null
            }
        },
    )

    val qBittorrentAdapter = QBittorrentAdapter()
    val synologyDownloadStationAdapter = SynologyDownloadStationAdapter { profile, destination ->
        val parsed = SmbWatchConfig.parsePath(profile.smbShareUnc) ?: return@SynologyDownloadStationAdapter false
        val pwd = settingsRepository.getManagedServerSmbPassword(profile.id)
        val cfg = SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = profile.smbUsername,
            password = pwd,
            domain = profile.smbDomain,
            anonymous = profile.smbAnonymous,
        )
        val baseSub = listOf(parsed.second, parsed.third.replace('\\', '/').trim('/'))
            .filter { it.isNotEmpty() }
            .joinToString("/")
        val cleanDest = destination.trim().replace('\\', '/').trim('/')
        val subRel = when {
            cleanDest.equals(baseSub, ignoreCase = true) -> ""
            cleanDest.startsWith("$baseSub/", ignoreCase = true) -> cleanDest.substring(baseSub.length + 1)
            else -> cleanDest.substringAfter(parsed.second, "").trim('/')
        }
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

    val bookToServerUploader = BookToServerUploader(
        context = application,
        settingsRepository = settingsRepository,
        catalogRepository = catalogRepository,
        userDatabase = userDatabase,
        smbWatchClient = smbWatchClient,
        torrentEngine = torrentEngine,
        watchFolderExporter = watchFolderExporter,
        torrentStorageManager = torrentStorageManager,
        adapterProvider = ::torrentClientAdapter,
    )

    val remoteTorrentLinker = RemoteTorrentLinker(
        settingsRepository = settingsRepository,
        catalogRepository = catalogRepository,
        userDatabase = userDatabase,
        smbWatchClient = smbWatchClient,
        torrentEngine = torrentEngine,
        torrentStorageManager = torrentStorageManager,
        adapterProvider = ::torrentClientAdapter,
    )
}

class RuBooksApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        DesktopContextHolder.appInstance = this
        com.rubooks.app.desktop.DesktopNativeLoader.ensureLibtorrentLoaded()
        AppDebugLog.init(this)
        container = AppContainer(this)
    }
}
