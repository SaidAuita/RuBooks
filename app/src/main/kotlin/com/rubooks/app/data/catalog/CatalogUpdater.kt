package com.rubooks.app.data.catalog

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import com.rubooks.app.data.model.CatalogMirrorMode
import com.rubooks.app.data.model.CatalogPatchManifest
import com.rubooks.app.data.model.CatalogPatchPlanner
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.PendingCatalogPatch
import com.rubooks.app.data.model.RemoteCatalogReleaseInfo
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.torrent.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

private const val RELEASES_API_URL = "https://api.github.com/repos/SaidAuita/RuBooks/releases"
private const val BASE_RELEASE_TAG = "BASE"
private const val UPDATES_RELEASE_TAG = "UPDATES"
private const val UPDATES_MANIFEST_ASSET = "updates_manifest.json"
private const val HF_DATASET_BASE_URL = "https://huggingface.co/datasets/SaidAuitaKlg/RuBooks-Catalog/resolve/main"
private const val HF_BASE_MANIFEST_URL = "$HF_DATASET_BASE_URL/base/base_manifest.json"
private const val HF_UPDATES_MANIFEST_URL = "$HF_DATASET_BASE_URL/updates/updates_manifest.json"
private const val SMB_RELEASE_SCHEME = "smb-release://"

private val P2P_OPEN_TRACKERS = listOf(
    "udp://open.demonii.com:1337/announce",
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://opentor.net:6969",
)

class CatalogUpdater(
    private val catalogRepository: CatalogRepository,
    private val smbWatchClient: SmbWatchClient? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val appContext: Context? = null,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLatestDatabaseRelease(
        localStats: CatalogStats? = null,
        mirrorMode: CatalogMirrorMode = CatalogMirrorMode.AUTO,
    ): Result<RemoteCatalogReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            when (mirrorMode) {
                CatalogMirrorMode.LOCAL_SMB -> {
                    val smbCfg = settingsRepository?.resolveCatalogReleasesSmbConfig(explicitSmbMode = true)
                        ?: error("Не указан SMB-путь к папке релизов (Настройки → О приложении → Режим разработчика)")
                    fetchFromSmb(smbCfg, localStats)
                }
                CatalogMirrorMode.HUGGING_FACE_ONLY -> fetchFromHuggingFace(localStats)
                CatalogMirrorMode.GITHUB_ONLY -> fetchFromGitHub(localStats, includeHfFallback = false)
                CatalogMirrorMode.AUTO -> {
                    val autoSmbCfg = settingsRepository?.resolveCatalogReleasesSmbConfig(explicitSmbMode = false)
                    if (autoSmbCfg != null) {
                        val smbRes = runCatching { fetchFromSmb(autoSmbCfg, localStats) }
                        if (smbRes.isSuccess) return@runCatching smbRes.getOrThrow()
                    }
                    runCatching {
                        fetchFromGitHub(localStats, includeHfFallback = true)
                    }.getOrElse { ghError ->
                        runCatching {
                            fetchFromHuggingFace(localStats)
                        }.getOrElse { hfError ->
                            error("Не удалось подключиться к GitHub (${ghError.message}) и Hugging Face (${hfError.message})")
                        }
                    }
                }
            }
        }
    }

    private suspend fun fetchFromSmb(
        smbConfig: SmbWatchConfig,
        localStats: CatalogStats?,
    ): RemoteCatalogReleaseInfo {
        val smb = smbWatchClient ?: error("SMB-клиент не инициализирован")
        val baseEntries = smb.listFilesInDirectory(smbConfig).getOrThrow()
        val byName = baseEntries.associateBy { it.fileName.lowercase() }

        val catEntry = byName["rubooks_catalog.db"]
        val covEntry = byName[CoversQualityPreset.STANDARD.assetFileName.lowercase()]
        val hiEntry = byName[CoversQualityPreset.HIGH_RES.assetFileName.lowercase()]
        val baseManifestEntry = byName["base_manifest.json"]

        var meta = BaseManifestMetadata()
        if (baseManifestEntry != null) {
            val manifestText = smb.readTextFileFromShare(smbConfig, baseManifestEntry.relativePath).getOrNull()
            if (!manifestText.isNullOrBlank()) {
                meta = parseBaseManifestMetadata(manifestText)
            }
        }

        var baseEpoch = meta.baseEpoch
        val remoteSchemaVer = meta.schemaVersion
        var catBuiltAt = meta.catalogBuiltAt
        var covBuiltAt = meta.coversBuiltAt
        var hiBuiltAt = meta.hiResCoversBuiltAt

        if (catBuiltAt.isBlank() && catEntry != null && catEntry.modifiedAtMs > 0L) {
            catBuiltAt = formatIsoUtc(catEntry.modifiedAtMs)
        }
        if (covBuiltAt.isBlank() && covEntry != null && covEntry.modifiedAtMs > 0L) {
            covBuiltAt = formatIsoUtc(covEntry.modifiedAtMs)
        }
        if (hiBuiltAt.isBlank() && hiEntry != null && hiEntry.modifiedAtMs > 0L) {
            hiBuiltAt = formatIsoUtc(hiEntry.modifiedAtMs)
        }

        var plannedPatches: List<PendingCatalogPatch> = emptyList()
        var catchupPatches: List<PendingCatalogPatch> = emptyList()
        val updateEntries = smb.listFilesInDirectory(smbConfig, extraSubDir = "updates").getOrDefault(emptyList())
        val updByName = updateEntries.associateBy { it.fileName.lowercase() }
        val updManifestEntry = updByName[UPDATES_MANIFEST_ASSET.lowercase()] ?: byName[UPDATES_MANIFEST_ASSET.lowercase()]
        if (updManifestEntry != null) {
            val updText = smb.readTextFileFromShare(smbConfig, updManifestEntry.relativePath).getOrNull()
            if (!updText.isNullOrBlank()) {
                val manifest = runCatching {
                    json.decodeFromString(CatalogPatchManifest.serializer(), updText)
                }.getOrNull()
                if (manifest != null) {
                    if (baseEpoch.isBlank()) baseEpoch = manifest.baseEpoch.trim()
                    val smbAssetMap = linkedMapOf<String, Pair<String, Long>>()
                    for (e in updateEntries + baseEntries) {
                        smbAssetMap[e.fileName] = "$SMB_RELEASE_SCHEME${e.relativePath}" to e.sizeBytes
                    }
                    val appliedSet = localStats?.appliedPatches?.toSet().orEmpty()
                    val localEpoch = localStats?.baseEpoch?.trim().orEmpty()
                    val localBuiltAt = localStats?.builtAt?.trim().orEmpty()
                    plannedPatches = CatalogPatchPlanner.planPendingPatches(
                        manifest = manifest,
                        localBaseEpoch = localEpoch,
                        appliedPatchIds = appliedSet,
                        assetMap = smbAssetMap,
                        localBuiltAt = localBuiltAt,
                    )
                    catchupPatches = CatalogPatchPlanner.planCoverCatchupPatches(
                        manifest = manifest,
                        localBaseEpoch = localEpoch,
                        appliedPatchIds = appliedSet,
                        assetMap = smbAssetMap,
                    )
                }
            }
        }

        if (catEntry == null && plannedPatches.isEmpty() && covEntry == null && hiEntry == null) {
            error("В SMB-папке на ${smbConfig.host} не найдены файлы rubooks_catalog.db / covers.db")
        }

        return RemoteCatalogReleaseInfo(
            tagName = "SMB (${smbConfig.host})",
            catalogUrl = catEntry?.let { "$SMB_RELEASE_SCHEME${it.relativePath}" }.orEmpty(),
            catalogSizeBytes = catEntry?.sizeBytes ?: 0L,
            coversUrl = covEntry?.let { "$SMB_RELEASE_SCHEME${it.relativePath}" },
            coversSizeBytes = covEntry?.sizeBytes ?: 0L,
            hiResCoversUrl = hiEntry?.let { "$SMB_RELEASE_SCHEME${it.relativePath}" },
            hiResCoversSizeBytes = hiEntry?.sizeBytes ?: 0L,
            baseEpoch = baseEpoch,
            remoteSchemaVersion = remoteSchemaVer,
            remoteCatalogBuiltAt = catBuiltAt,
            remoteCoversBuiltAt = covBuiltAt,
            remoteHiResCoversBuiltAt = hiBuiltAt,
            updatesTagName = if (plannedPatches.isNotEmpty() || catchupPatches.isNotEmpty()) "UPDATES (SMB)" else "",
            pendingPatches = plannedPatches,
            coverCatchupPatches = catchupPatches,
            mirrorSourceLabel = "SMB Wi‑Fi",
            torrentMagnet = meta.torrentMagnet,
            torrentInfoHash = meta.torrentInfoHash,
            torrentFileUrl = meta.torrentFileRelPath.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/$it" }.orEmpty(),
            torrentSizeBytes = meta.torrentSizeBytes,
        )
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return sdf.format(java.util.Date(epochMs))
    }

    private fun fetchFromGitHub(
        localStats: CatalogStats?,
        includeHfFallback: Boolean,
    ): RemoteCatalogReleaseInfo {
        val req = Request.Builder()
            .url(RELEASES_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "RuBooks-Android")
            .build()

        var dedicatedBaseRelease: RemoteCatalogReleaseInfo? = null
        var fallbackBaseRelease: RemoteCatalogReleaseInfo? = null
        var dedicatedBaseManifestUrl: String? = null
        var fallbackBaseManifestUrl: String? = null
        var updatesTag = ""
        var manifestUrl: String? = null
        val updatesAssetMap = linkedMapOf<String, Pair<String, Long>>()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("GitHub API вернул HTTP ${resp.code}")
            }
            val body = resp.body.string()
            val releases = json.parseToJsonElement(body).jsonArray
            for (entry in releases) {
                val obj = entry.jsonObject
                val draft = obj["draft"]?.jsonPrimitive?.content == "true"
                if (draft) continue
                val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
                val assets = obj["assets"]?.jsonArray ?: continue

                if (tag.equals(UPDATES_RELEASE_TAG, ignoreCase = true)) {
                    updatesTag = tag
                    for (asset in assets) {
                        val a = asset.jsonObject
                        val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                        val dlUrl = a["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
                        val size = a["size"]?.jsonPrimitive?.longOrNull ?: 0L
                        if (name.isNotBlank() && dlUrl.isNotBlank()) {
                            updatesAssetMap[name] = dlUrl to size
                            if (name.equals(UPDATES_MANIFEST_ASSET, ignoreCase = true)) {
                                manifestUrl = dlUrl
                            }
                        }
                    }
                    continue
                }

                val isDedicatedBase = tag.equals(BASE_RELEASE_TAG, ignoreCase = true)
                if (!isDedicatedBase && (dedicatedBaseRelease != null || fallbackBaseRelease != null)) {
                    continue
                }

                var catUrl: String? = null
                var catSize = 0L
                var covUrl: String? = null
                var covSize = 0L
                var hiResUrl: String? = null
                var hiResSize = 0L
                var baseManifestAssetUrl: String? = null

                for (asset in assets) {
                    val a = asset.jsonObject
                    val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                    val dlUrl = a["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
                    val size = a["size"]?.jsonPrimitive?.longOrNull ?: 0L
                    when {
                        name.equals("rubooks_catalog.db", ignoreCase = true) && dlUrl.isNotBlank() -> {
                            catUrl = dlUrl
                            catSize = size
                        }
                        name.equals(CoversQualityPreset.STANDARD.assetFileName, ignoreCase = true) && dlUrl.isNotBlank() -> {
                            covUrl = dlUrl
                            covSize = size
                        }
                        name.equals(CoversQualityPreset.HIGH_RES.assetFileName, ignoreCase = true) && dlUrl.isNotBlank() -> {
                            hiResUrl = dlUrl
                            hiResSize = size
                        }
                        name.equals("base_manifest.json", ignoreCase = true) && dlUrl.isNotBlank() -> {
                            baseManifestAssetUrl = dlUrl
                        }
                    }
                }
                if (!catUrl.isNullOrBlank()) {
                    val parsedBase = RemoteCatalogReleaseInfo(
                        tagName = tag,
                        catalogUrl = catUrl,
                        catalogSizeBytes = catSize,
                        coversUrl = covUrl,
                        coversSizeBytes = covSize,
                        hiResCoversUrl = hiResUrl,
                        hiResCoversSizeBytes = hiResSize,
                        mirrorSourceLabel = if (includeHfFallback) "GitHub (резерв HF)" else "GitHub",
                        fallbackCatalogUrl = if (includeHfFallback) "$HF_DATASET_BASE_URL/base/rubooks_catalog.db" else null,
                        fallbackCoversUrl = if (includeHfFallback) "$HF_DATASET_BASE_URL/base/${CoversQualityPreset.STANDARD.assetFileName}" else null,
                        fallbackHiResCoversUrl = if (includeHfFallback) "$HF_DATASET_BASE_URL/base/${CoversQualityPreset.HIGH_RES.assetFileName}" else null,
                    )
                    if (isDedicatedBase) {
                        dedicatedBaseRelease = parsedBase
                        dedicatedBaseManifestUrl = baseManifestAssetUrl
                    } else if (fallbackBaseRelease == null) {
                        fallbackBaseRelease = parsedBase
                        fallbackBaseManifestUrl = baseManifestAssetUrl
                    }
                }
            }
        }

        val baseRelease = dedicatedBaseRelease ?: fallbackBaseRelease
        val selectedBaseManifestUrl = if (dedicatedBaseRelease != null) dedicatedBaseManifestUrl else fallbackBaseManifestUrl
        val baseManifestMeta = selectedBaseManifestUrl
            ?.let { url -> runCatching { fetchText(url) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?.let(::parseBaseManifestMetadata)
            ?: BaseManifestMetadata()
        var manifestBaseEpoch = baseManifestMeta.baseEpoch
        var plannedPatches: List<PendingCatalogPatch> = emptyList()
        var catchupPatches: List<PendingCatalogPatch> = emptyList()

        val mUrl = manifestUrl
        if (!mUrl.isNullOrBlank() && updatesAssetMap.isNotEmpty()) {
            val manifestText = runCatching { fetchText(mUrl) }.getOrNull()
            if (!manifestText.isNullOrBlank()) {
                val manifest = runCatching {
                    json.decodeFromString(CatalogPatchManifest.serializer(), manifestText)
                }.getOrNull()
                if (manifest != null) {
                    manifestBaseEpoch = manifest.baseEpoch.trim()
                    val appliedSet = localStats?.appliedPatches?.toSet().orEmpty()
                    val localEpoch = localStats?.baseEpoch?.trim().orEmpty()
                    val localBuiltAt = localStats?.builtAt?.trim().orEmpty()
                    plannedPatches = CatalogPatchPlanner.planPendingPatches(
                        manifest = manifest,
                        localBaseEpoch = localEpoch,
                        appliedPatchIds = appliedSet,
                        assetMap = updatesAssetMap,
                        localBuiltAt = localBuiltAt,
                    ).map { withHfPatchFallbacks(it, includeHfFallback) }
                    catchupPatches = CatalogPatchPlanner.planCoverCatchupPatches(
                        manifest = manifest,
                        localBaseEpoch = localEpoch,
                        appliedPatchIds = appliedSet,
                        assetMap = updatesAssetMap,
                    ).map { withHfPatchFallbacks(it, includeHfFallback) }
                }
            }
        }

        val resolvedBase = baseRelease ?: if (localStats?.dbPath != null && updatesTag.isNotBlank()) {
            RemoteCatalogReleaseInfo(
                tagName = updatesTag,
                catalogUrl = "",
                catalogSizeBytes = 0L,
                coversUrl = null,
                coversSizeBytes = 0L,
                mirrorSourceLabel = if (includeHfFallback) "GitHub (резерв HF)" else "GitHub",
            )
        } else {
            error("В релизах GitHub пока не найден файл rubooks_catalog.db")
        }

        return resolvedBase.copy(
            baseEpoch = manifestBaseEpoch,
            remoteSchemaVersion = baseManifestMeta.schemaVersion,
            remoteCatalogBuiltAt = baseManifestMeta.catalogBuiltAt,
            remoteCoversBuiltAt = baseManifestMeta.coversBuiltAt,
            remoteHiResCoversBuiltAt = baseManifestMeta.hiResCoversBuiltAt,
            updatesTagName = updatesTag,
            pendingPatches = plannedPatches,
            coverCatchupPatches = catchupPatches,
            torrentMagnet = baseManifestMeta.torrentMagnet,
            torrentInfoHash = baseManifestMeta.torrentInfoHash,
            torrentFileUrl = baseManifestMeta.torrentFileRelPath.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/$it" }.orEmpty(),
            torrentSizeBytes = baseManifestMeta.torrentSizeBytes,
        )
    }

    private fun withHfPatchFallbacks(
        patch: PendingCatalogPatch,
        includeHfFallback: Boolean,
    ): PendingCatalogPatch {
        if (!includeHfFallback) return patch
        return patch.copy(
            fallbackCatalogUrl = patch.entry.catalogAsset.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/updates/$it" },
            fallbackCoversUrl = patch.entry.coversAsset.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/updates/$it" },
            fallbackHiResCoversUrl = patch.entry.coversHiResAsset.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/updates/$it" },
        )
    }

    private fun fetchFromHuggingFace(localStats: CatalogStats?): RemoteCatalogReleaseInfo {
        val baseManifestText = fetchText(HF_BASE_MANIFEST_URL)
        val parsedMeta = parseBaseManifestMetadata(baseManifestText)
        val baseObj = json.parseToJsonElement(baseManifestText).jsonObject
        val baseEpoch = parsedMeta.baseEpoch
        val filesObj = baseObj["files"]?.jsonObject

        val catObj = filesObj?.get("rubooks_catalog.db")?.jsonObject
        val covObj = filesObj?.get(CoversQualityPreset.STANDARD.assetFileName)?.jsonObject
        val hiObj = filesObj?.get(CoversQualityPreset.HIGH_RES.assetFileName)?.jsonObject

        val catSize = catObj?.get("size_bytes")?.jsonPrimitive?.longOrNull ?: 0L
        val covSize = covObj?.get("size_bytes")?.jsonPrimitive?.longOrNull ?: 0L
        val hiSize = hiObj?.get("size_bytes")?.jsonPrimitive?.longOrNull ?: 0L
        val remoteSchemaVer = parsedMeta.schemaVersion
        val catBuiltAt = parsedMeta.catalogBuiltAt
        val covBuiltAt = parsedMeta.coversBuiltAt
        val hiBuiltAt = parsedMeta.hiResCoversBuiltAt

        val catExists = filesObj?.containsKey("rubooks_catalog.db") == true
        val covExists = filesObj?.containsKey(CoversQualityPreset.STANDARD.assetFileName) == true
        val hiExists = filesObj?.containsKey(CoversQualityPreset.HIGH_RES.assetFileName) == true

        var manifestEpoch = baseEpoch
        var plannedPatches: List<PendingCatalogPatch> = emptyList()
        var catchupPatches: List<PendingCatalogPatch> = emptyList()
        val updatesManifestText = runCatching { fetchText(HF_UPDATES_MANIFEST_URL) }.getOrNull()
        if (!updatesManifestText.isNullOrBlank()) {
            val manifest = runCatching {
                json.decodeFromString(CatalogPatchManifest.serializer(), updatesManifestText)
            }.getOrNull()
            if (manifest != null) {
                if (manifestEpoch.isBlank()) manifestEpoch = manifest.baseEpoch.trim()
                val hfAssetMap = linkedMapOf<String, Pair<String, Long>>()
                for (p in manifest.patches) {
                    if (p.catalogAsset.isNotBlank()) hfAssetMap[p.catalogAsset] = "$HF_DATASET_BASE_URL/updates/${p.catalogAsset}" to 0L
                    if (p.coversAsset.isNotBlank()) hfAssetMap[p.coversAsset] = "$HF_DATASET_BASE_URL/updates/${p.coversAsset}" to 0L
                    if (p.coversHiResAsset.isNotBlank()) hfAssetMap[p.coversHiResAsset] = "$HF_DATASET_BASE_URL/updates/${p.coversHiResAsset}" to 0L
                }
                val appliedSet = localStats?.appliedPatches?.toSet().orEmpty()
                val localEpoch = localStats?.baseEpoch?.trim().orEmpty()
                val localBuiltAt = localStats?.builtAt?.trim().orEmpty()
                plannedPatches = CatalogPatchPlanner.planPendingPatches(
                    manifest = manifest,
                    localBaseEpoch = localEpoch,
                    appliedPatchIds = appliedSet,
                    assetMap = hfAssetMap,
                    localBuiltAt = localBuiltAt,
                )
                catchupPatches = CatalogPatchPlanner.planCoverCatchupPatches(
                    manifest = manifest,
                    localBaseEpoch = localEpoch,
                    appliedPatchIds = appliedSet,
                    assetMap = hfAssetMap,
                )
            }
        }

        return RemoteCatalogReleaseInfo(
            tagName = "BASE (HF)",
            catalogUrl = if (catExists) "$HF_DATASET_BASE_URL/base/rubooks_catalog.db" else "",
            catalogSizeBytes = catSize,
            coversUrl = if (covExists) "$HF_DATASET_BASE_URL/base/${CoversQualityPreset.STANDARD.assetFileName}" else null,
            coversSizeBytes = covSize,
            hiResCoversUrl = if (hiExists) "$HF_DATASET_BASE_URL/base/${CoversQualityPreset.HIGH_RES.assetFileName}" else null,
            hiResCoversSizeBytes = hiSize,
            baseEpoch = manifestEpoch,
            remoteSchemaVersion = remoteSchemaVer,
            remoteCatalogBuiltAt = catBuiltAt,
            remoteCoversBuiltAt = covBuiltAt,
            remoteHiResCoversBuiltAt = hiBuiltAt,
            updatesTagName = if (plannedPatches.isNotEmpty() || catchupPatches.isNotEmpty()) "UPDATES (HF)" else "",
            pendingPatches = plannedPatches,
            coverCatchupPatches = catchupPatches,
            mirrorSourceLabel = "Hugging Face",
            torrentMagnet = parsedMeta.torrentMagnet,
            torrentInfoHash = parsedMeta.torrentInfoHash,
            torrentFileUrl = parsedMeta.torrentFileRelPath.takeIf { it.isNotBlank() }?.let { "$HF_DATASET_BASE_URL/$it" }.orEmpty(),
            torrentSizeBytes = parsedMeta.torrentSizeBytes,
        )
    }

    suspend fun downloadAndApplyIncrementalUpdates(
        release: RemoteCatalogReleaseInfo,
        includeCovers: Boolean,
        coversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val patches = release.pendingPatches
            require(patches.isNotEmpty()) { "Нет доступных обновлений для установки" }
            val catDir = catalogRepository.catalogDir()
            val totalBatchBytes = release.pendingDownloadBytes(includeCovers, coversQuality).coerceAtLeast(1L)
            var cumulativeDone = 0L
            var stats = catalogRepository.getStats()

            patches.forEachIndexed { idx, patch ->
                val stepPrefix = if (patches.size > 1) "[${idx + 1}/${patches.size}] " else ""
                val patchLabel = patch.entry.title.ifBlank { patch.entry.id }
                val tmpCat = File(catDir, "catalog_patch_${patch.entry.id}.dl.tmp")
                downloadFile(
                    url = patch.catalogUrl,
                    fallbackUrl = patch.fallbackCatalogUrl,
                    expectedSize = patch.catalogSizeBytes,
                    destFile = tmpCat,
                    stage = "${stepPrefix}Скачивание патча $patchLabel...",
                    onProgress = { stage, dl, _, speed ->
                        onProgress(stage, (cumulativeDone + dl).coerceAtMost(totalBatchBytes), totalBatchBytes, speed)
                    },
                )
                cumulativeDone += patch.catalogSizeBytes.coerceAtLeast(tmpCat.length())
                onProgress("${stepPrefix}Объединение книг ($patchLabel)...", cumulativeDone.coerceAtMost(totalBatchBytes), totalBatchBytes, 0L)
                stats = catalogRepository.applyCatalogDeltaDbFile(tmpCat, patch.entry).getOrThrow()

                val covAsset = if (includeCovers) patch.coversAssetFor(coversQuality) else null
                if (covAsset != null) {
                    val (covUrl, covSize) = covAsset
                    val tmpCov = File(catDir, "covers_patch_${patch.entry.id}.dl.tmp")
                    downloadFile(
                        url = covUrl,
                        fallbackUrl = patch.fallbackCoversUrlFor(coversQuality),
                        expectedSize = covSize,
                        destFile = tmpCov,
                        stage = "${stepPrefix}Скачивание обложек $patchLabel...",
                        onProgress = { stage, dl, _, speed ->
                            onProgress(stage, (cumulativeDone + dl).coerceAtMost(totalBatchBytes), totalBatchBytes, speed)
                        },
                    )
                    cumulativeDone += covSize.coerceAtLeast(tmpCov.length())
                    onProgress("${stepPrefix}Обновление обложек ($patchLabel)...", cumulativeDone.coerceAtMost(totalBatchBytes), totalBatchBytes, 0L)
                    stats = catalogRepository.applyCoversDeltaDbFile(tmpCov, patch.entry.createdAt).getOrThrow()
                }
            }
            stats
        }
    }

    private data class BaseManifestMetadata(
        val baseEpoch: String = "",
        val schemaVersion: Int = 1,
        val catalogBuiltAt: String = "",
        val coversBuiltAt: String = "",
        val hiResCoversBuiltAt: String = "",
        val torrentMagnet: String = "",
        val torrentInfoHash: String = "",
        val torrentFileRelPath: String = "",
        val torrentSizeBytes: Long = 0L,
    )

    private fun parseBaseManifestMetadata(manifestText: String): BaseManifestMetadata {
        return runCatching {
            val baseObj = json.parseToJsonElement(manifestText).jsonObject
            var baseEpoch = baseObj["base_epoch"]?.jsonPrimitive?.content.orEmpty().trim()
            val filesObj = baseObj["files"]?.jsonObject
            val catMeta = filesObj?.get("rubooks_catalog.db")?.jsonObject?.get("meta")?.jsonObject
            val schemaVer = catMeta?.get("schema_version")?.jsonPrimitive?.content?.toIntOrNull() ?: 1
            val catBuiltAt = catMeta?.get("built_at")?.jsonPrimitive?.content.orEmpty().trim()
            if (baseEpoch.isBlank()) {
                baseEpoch = catMeta?.get("base_epoch")?.jsonPrimitive?.content.orEmpty().trim()
            }
            val covBuiltAt = filesObj?.get(CoversQualityPreset.STANDARD.assetFileName)
                ?.jsonObject?.get("meta")?.jsonObject?.get("built_at")?.jsonPrimitive?.content.orEmpty().trim()
            val hiBuiltAt = filesObj?.get(CoversQualityPreset.HIGH_RES.assetFileName)
                ?.jsonObject?.get("meta")?.jsonObject?.get("built_at")?.jsonPrimitive?.content.orEmpty().trim()
            val torObj = baseObj["torrent"]?.jsonObject
            val torMagnet = torObj?.get("magnet")?.jsonPrimitive?.content.orEmpty().trim()
            val torHash = torObj?.get("info_hash")?.jsonPrimitive?.content.orEmpty().trim()
            val torFile = torObj?.get("torrent_file")?.jsonPrimitive?.content.orEmpty().trim()
            val torSize = torObj?.get("size_bytes")?.jsonPrimitive?.longOrNull ?: 0L
            BaseManifestMetadata(
                baseEpoch = baseEpoch,
                schemaVersion = schemaVer,
                catalogBuiltAt = catBuiltAt,
                coversBuiltAt = covBuiltAt,
                hiResCoversBuiltAt = hiBuiltAt,
                torrentMagnet = torMagnet,
                torrentInfoHash = torHash,
                torrentFileRelPath = torFile,
                torrentSizeBytes = torSize,
            )
        }.getOrDefault(BaseManifestMetadata())
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RuBooks-Android")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body.string()
        }
    }

    suspend fun downloadAndInstallCatalog(
        release: RemoteCatalogReleaseInfo,
        includeCovers: Boolean,
        coversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val catDir = catalogRepository.catalogDir()
            val tmpCat = File(catDir, "rubooks_catalog.dl.tmp")
            downloadFile(
                url = release.catalogUrl,
                fallbackUrl = release.fallbackCatalogUrl,
                expectedSize = release.catalogSizeBytes,
                destFile = tmpCat,
                stage = "Скачивание базы каталога (${release.tagName})...",
                onProgress = onProgress,
            )
            onProgress("Подключение базы каталога...", release.catalogSizeBytes, release.catalogSizeBytes, 0L)
            var stats = catalogRepository.installCatalogDbFile(tmpCat).getOrThrow()

            if (includeCovers) {
                val (url, size) = release.coversAssetFor(coversQuality)
                    ?: error("В релизе ${release.tagName} пока нет файла ${coversQuality.assetFileName}")
                val tmpCovers = File(catDir, "covers.dl.tmp")
                downloadFile(
                    url = url,
                    fallbackUrl = release.fallbackCoversUrlFor(coversQuality),
                    expectedSize = size,
                    destFile = tmpCovers,
                    stage = "Скачивание обложек (${coversQuality.shortTitleRu})...",
                    onProgress = onProgress,
                )
                onProgress("Подключение обложек...", size, size, 0L)
                stats = catalogRepository.installCoversDbFile(tmpCovers).getOrThrow()
                stats = replayCoverCatchupPatches(catDir, release, coversQuality, stats, onProgress)
            }
            stats
        }
    }

    suspend fun downloadAndInstallCoversOnly(
        release: RemoteCatalogReleaseInfo,
        coversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val (coversUrl, coversSize) = release.coversAssetFor(coversQuality)
                ?: error("В релизе ${release.tagName} нет файла ${coversQuality.assetFileName}")
            val catDir = catalogRepository.catalogDir()
            val tmpCovers = File(catDir, "covers.dl.tmp")
            downloadFile(
                url = coversUrl,
                fallbackUrl = release.fallbackCoversUrlFor(coversQuality),
                expectedSize = coversSize,
                destFile = tmpCovers,
                stage = "Скачивание обложек (${coversQuality.shortTitleRu})...",
                onProgress = onProgress,
            )
            onProgress("Подключение обложек...", coversSize, coversSize, 0L)
            val baseStats = catalogRepository.installCoversDbFile(tmpCovers).getOrThrow()
            replayCoverCatchupPatches(catDir, release, coversQuality, baseStats, onProgress)
        }
    }

    private suspend fun replayCoverCatchupPatches(
        catDir: File,
        release: RemoteCatalogReleaseInfo,
        coversQuality: CoversQualityPreset,
        initialStats: CatalogStats,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): CatalogStats {
        val catchups = release.coverCatchupPatches.filter { it.coversAssetFor(coversQuality) != null }
        if (catchups.isEmpty()) return initialStats
        var stats = initialStats
        catchups.forEachIndexed { idx, patch ->
            val (covUrl, covSize) = patch.coversAssetFor(coversQuality) ?: return@forEachIndexed
            val patchLabel = patch.entry.title.ifBlank { patch.entry.id }
            val stepPrefix = if (catchups.size > 1) "[${idx + 1}/${catchups.size}] " else ""
            val tmpCov = File(catDir, "covers_catchup_${patch.entry.id}.dl.tmp")
            downloadFile(
                url = covUrl,
                fallbackUrl = patch.fallbackCoversUrlFor(coversQuality),
                expectedSize = covSize,
                destFile = tmpCov,
                stage = "${stepPrefix}Докачка обложек $patchLabel...",
                onProgress = onProgress,
            )
            val size = covSize.coerceAtLeast(tmpCov.length())
            onProgress("${stepPrefix}Обновление обложек ($patchLabel)...", size, size, 0L)
            stats = catalogRepository.applyCoversDeltaDbFile(tmpCov, patch.entry.createdAt).getOrThrow()
        }
        return stats
    }

    private suspend fun downloadFile(
        url: String,
        fallbackUrl: String? = null,
        expectedSize: Long,
        destFile: File,
        stage: String,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
        try {
            downloadFileSingle(url, expectedSize, destFile, stage, onProgress)
        } catch (primaryErr: Exception) {
            val fb = fallbackUrl?.takeIf { it.isNotBlank() && it != url }
            if (fb == null) throw primaryErr
            downloadFileSingle(fb, expectedSize, destFile, "$stage (резерв HF)", onProgress)
        }
    }

    private suspend fun downloadFileSingle(
        url: String,
        expectedSize: Long,
        destFile: File,
        stage: String,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
        if (destFile.exists()) destFile.delete()
        if (url.startsWith(SMB_RELEASE_SCHEME)) {
            val relPath = url.removePrefix(SMB_RELEASE_SCHEME)
            val smb = smbWatchClient ?: error("SMB-клиент недоступен")
            val cfg = settingsRepository?.resolveCatalogReleasesSmbConfig(explicitSmbMode = true)
                ?: error("SMB-путь к папке релизов не настроен")
            onProgress(stage, 0L, expectedSize.coerceAtLeast(1L), 0L)
            smb.downloadFileFromShare(
                config = cfg,
                remoteRelativePath = relPath,
                destFile = destFile,
                expectedSize = expectedSize,
                minBytes = 256L,
                onProgress = { dl, total, speed ->
                    onProgress(stage, dl, total.coerceAtLeast(1L), speed)
                },
            ).getOrThrow()
            return
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RuBooks-Android")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Ошибка загрузки файла: HTTP ${resp.code}")
            }
            val body = resp.body
            val total = body.contentLength().takeIf { it > 0L } ?: expectedSize.coerceAtLeast(1L)
            var downloaded = 0L
            val startedNs = System.nanoTime()
            var lastReportMs = 0L
            val buf = ByteArray(64 * 1024)

            onProgress(stage, 0L, total, 0L)
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { out ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 250L) {
                            lastReportMs = now
                            val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                            onProgress(stage, downloaded, total, (downloaded / elapsedSec).toLong())
                        }
                    }
                    out.flush()
                }
            }
            onProgress(stage, downloaded, total, 0L)
        }
    }

    suspend fun downloadDatabasesViaTorrent(
        torrentEngine: TorrentEngine,
        magnetOrHash: String,
        torrentFileUrl: String = "",
        includeCovers: Boolean,
        coversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        val raw = magnetOrHash.trim()
        if (raw.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Укажите magnet-ссылку или 40-символьный info_hash"))
        }

        val baseMagnet = if (raw.startsWith("magnet:", ignoreCase = true)) {
            raw
        } else {
            val cleanHash = raw.replace(Regex("[^0-9a-fA-F]"), "").lowercase()
            if (cleanHash.length != 40) {
                return@withContext Result.failure(IllegalArgumentException("Некорректный magnet или 40-символьный info_hash"))
            }
            "magnet:?xt=urn:btih:$cleanHash&dn=RuBooks_Base"
        }

        val enrichedMagnet = buildString {
            append(baseMagnet)
            P2P_OPEN_TRACKERS.forEach { tr ->
                if (!baseMagnet.contains(tr, ignoreCase = true)) {
                    append("&tr=").append(URLEncoder.encode(tr, "UTF-8"))
                }
            }
        }

        val pm = appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RuBooks:TorrentDbSync")?.apply {
                setReferenceCounted(false)
                acquire(60L * 60L * 1000L)
            }
        }.getOrNull()
        val wm = appContext?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val wifiLock = runCatching {
            wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "RuBooks:TorrentDbWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val tempDir = File(catalogRepository.catalogDir(), "torrent_db_dl").apply {
            deleteRecursively()
            mkdirs()
        }

        var handle: TorrentHandle? = null
        val sm = torrentEngine.getOrStartSessionForDbSync()

        try {
            if (sm.isPaused) sm.resume()
            onProgress("Торрент (P2P): загрузка метаданных…", 0L, 1L, 0L)

            var ti: TorrentInfo? = null
            if (torrentFileUrl.isNotBlank()) {
                ti = runCatching {
                    val req = Request.Builder()
                        .url(torrentFileUrl)
                        .header("User-Agent", "RuBooks-Android")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val bytes = resp.body.bytes()
                        if (bytes.size > 64) TorrentInfo.bdecode(bytes) else null
                    }
                }.getOrNull()
            }

            if (ti == null) {
                onProgress("Торрент (P2P): поиск метаданных по DHT/трекерам…", 0L, 1L, 0L)
                val metaBytes = sm.fetchMagnet(enrichedMagnet, 90, tempDir)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Не удалось получить метаданные торрента (проверьте сеть / DHT)"),
                    )
                ti = TorrentInfo.bdecode(metaBytes)
            }

            val numFiles = ti.numFiles()
            val files = ti.files()
            val wantedCoversFileName = coversQuality.assetFileName.lowercase()
            val fallbackCoversFileName = CoversQualityPreset.STANDARD.assetFileName.lowercase()

            var hasExactCovers = false
            for (i in 0 until numFiles) {
                val fn = files.filePath(i).replace('\\', '/').substringAfterLast('/').lowercase()
                if (fn == wantedCoversFileName) {
                    hasExactCovers = true
                    break
                }
            }
            val targetCoversName = if (hasExactCovers) wantedCoversFileName else fallbackCoversFileName

            val wantedIndices = ArrayList<Int>()
            val priorities = Array(numFiles) { Priority.IGNORE }

            for (i in 0 until numFiles) {
                val fileName = files.filePath(i).replace('\\', '/').substringAfterLast('/').lowercase()
                val want = when {
                    fileName == "rubooks_catalog.db" -> true
                    includeCovers && fileName == targetCoversName -> true
                    else -> false
                }
                if (want) {
                    wantedIndices.add(i)
                    priorities[i] = if (fileName == "rubooks_catalog.db") Priority.TOP_PRIORITY else Priority.DEFAULT
                }
            }

            if (wantedIndices.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("В торренте не найдены файлы баз RuBooks (*.db)"))
            }

            sm.download(ti, tempDir)
            var foundHandle = sm.find(ti.infoHash())
            var waitH = 0
            while (foundHandle == null && waitH < 30) {
                delay(150L)
                foundHandle = sm.find(ti.infoHash())
                waitH++
            }
            handle = foundHandle ?: return@withContext Result.failure(IllegalStateException("Не удалось запустить торрент-сессию"))

            P2P_OPEN_TRACKERS.forEach { tr ->
                runCatching { handle.addTracker(AnnounceEntry(tr)) }
            }
            handle.prioritizeFiles(priorities)
            handle.resume()
            runCatching { handle.forceReannounce() }
            runCatching { handle.forceDHTAnnounce() }

            val totalWantedBytes = wantedIndices.sumOf { files.fileSize(it).coerceAtLeast(1L) }

            while (isActive) {
                val fp = handle.fileProgress()
                val st = handle.status()
                var doneBytes = 0L
                var allDone = true
                for (idx in wantedIndices) {
                    val fSz = files.fileSize(idx).coerceAtLeast(1L)
                    val got = fp.getOrElse(idx) { 0L }.coerceAtMost(fSz)
                    doneBytes += got
                    if (got < fSz) allDone = false
                }

                val speedBps = st.downloadPayloadRate().toLong().coerceAtLeast(0L)
                val peers = st.numPeers()
                val seeds = st.numSeeds()
                val stageText = if (peers == 0 && doneBytes == 0L) {
                    "Торрент (P2P): поиск пиров (DHT: ${sm.stats().dhtNodes()})…"
                } else {
                    "Торрент (P2P): загрузка (с:$seeds / п:$peers)…"
                }
                onProgress(stageText, doneBytes, totalWantedBytes, speedBps)

                if (allDone) break
                delay(650L)
            }

            runCatching { sm.remove(handle) }
            handle = null

            onProgress("Установка скачанных баз…", totalWantedBytes, totalWantedBytes, 0L)
            var stats = catalogRepository.getStats()
            for (idx in wantedIndices) {
                val rel = files.filePath(idx).replace('\\', '/')
                val f = File(tempDir, rel)
                if (!f.isFile || f.length() == 0L) continue
                val low = f.name.lowercase()
                when {
                    low == "rubooks_catalog.db" -> {
                        onProgress("Установка rubooks_catalog.db…", totalWantedBytes, totalWantedBytes, 0L)
                        stats = catalogRepository.installCatalogDbFile(f).getOrThrow()
                    }
                    low == targetCoversName -> {
                        onProgress("Установка ${f.name}…", totalWantedBytes, totalWantedBytes, 0L)
                        stats = catalogRepository.installCoversDbFile(f).getOrThrow()
                    }
                }
            }
            Result.success(stats)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            handle?.let { h -> runCatching { sm.remove(h) } }
            runCatching { tempDir.deleteRecursively() }
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
        }
    }
}
