package com.rubooks.app.torrent

import android.app.Service

/**
 * На Windows 11 фоновый сервис Android не требуется — libtorrent4j работает напрямую в процессе приложения.
 */
class TorrentDownloadService : Service()
