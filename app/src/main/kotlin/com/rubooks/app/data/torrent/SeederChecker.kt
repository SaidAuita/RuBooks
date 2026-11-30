package com.rubooks.app.data.torrent

import com.rubooks.app.data.model.LiveSeedersResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Checks live availability cleanly:
 * - For `*.t-ru.org` HTTP trackers: skips `/scrape` (blocked with 403/WAF) and queries the primary
 *   `/ann` mirror first with fallback on network failure, avoiding parallel multi-mirror bursts.
 * - For standard HTTP/UDP trackers: uses BEP-15 / HTTP scrape when available.
 * - Falls back to libtorrent DHT peer lookup only when trackers return 0 or do not answer.
 */
class SeederChecker(
    private val dhtPeerLookup: suspend (hashHex: String) -> Int = { 0 },
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val defaultTruMirrors = listOf(
        "http://bt4.t-ru.org/ann?magnet",
        "http://bt.t-ru.org/ann?magnet",
        "http://bt2.t-ru.org/ann?magnet",
        "http://bt3.t-ru.org/ann?magnet",
    )

    private val publicUdpTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
    )

    private data class TrackerProbe(
        val host: String,
        val seeders: Int,
        val leechers: Int,
        val completed: Int = 0,
        val isPeersOnly: Boolean = false,
    )

    suspend fun checkMagnetSeeders(magnetUri: String): LiveSeedersResult = withContext(Dispatchers.IO) {
        val hashHex = extractInfoHashHex(magnetUri)
            ?: return@withContext LiveSeedersResult(0, 0, error = "Не найден info_hash в magnet-ссылке")

        val hashBytes = hexToBytes(hashHex)
        val magnetTrackers = extractTrackers(magnetUri)

        // Partition trackers so we never spam all 4 t-ru.org mirrors + /scrape in parallel.
        val magnetTruTrackers = magnetTrackers.filter { isTruTracker(it) }
        val truQueue = (magnetTruTrackers + defaultTruMirrors)
            .distinctBy { normalizeTrackerKey(it) }
            .take(3)

        val nonTruHttp = magnetTrackers.filter {
            !isTruTracker(it) && (it.startsWith("http://", true) || it.startsWith("https://", true))
        }
        val udpTrackers = (magnetTrackers.filter { it.startsWith("udp://", true) } + publicUdpTrackers)
            .distinct()

        // 1. Try non-t-ru HTTP trackers (if magnet carries any) + primary t-ru announce sequentially by mirror.
        var bestTru: TrackerProbe? = null
        for (tr in truQueue) {
            val probe = announceHttpTracker(tr, hashBytes)
            if (probe != null) {
                bestTru = probe
                break
            }
        }

        // Fast path: t-ru tracker responded cleanly with active peers -> no need to stall 4s on UDP/DHT.
        if (bestTru != null && (bestTru.seeders > 0 || bestTru.leechers > 0)) {
            return@withContext LiveSeedersResult(
                seeders = bestTru.seeders,
                leechers = bestTru.leechers,
                completed = bestTru.completed,
                source = bestTru.host,
                isPeersOnly = bestTru.isPeersOnly,
                isCappedAtAnnounceLimit = bestTru.isPeersOnly && bestTru.seeders >= 30,
            )
        }

        // 2. Otherwise query non-t-ru HTTP/UDP trackers + DHT in parallel.
        coroutineScope {
            val dhtDeferred = async { runCatching { dhtPeerLookup(hashHex) }.getOrDefault(0) }
            val otherJobs = (nonTruHttp + udpTrackers).map { tracker ->
                async {
                    when {
                        tracker.startsWith("http://", true) || tracker.startsWith("https://", true) ->
                            scrapeHttpTracker(tracker, hashBytes) ?: announceHttpTracker(tracker, hashBytes)
                        tracker.startsWith("udp://", true) ->
                            scrapeUdpTracker(tracker, hashBytes)
                        else -> null
                    }
                }
            }

            val otherResults = otherJobs.awaitAll().filterNotNull()
            val dhtPeers = dhtDeferred.await()

            val bestOther = otherResults.maxByOrNull { if (it.seeders > 0) it.seeders else it.leechers }
            when {
                bestOther != null && (bestOther.seeders > 0 || bestOther.leechers > 0) -> {
                    LiveSeedersResult(
                        seeders = bestOther.seeders,
                        leechers = bestOther.leechers,
                        completed = bestOther.completed,
                        source = bestOther.host,
                        isPeersOnly = bestOther.isPeersOnly,
                        isCappedAtAnnounceLimit = bestOther.isPeersOnly && bestOther.seeders >= 30,
                    )
                }
                dhtPeers > 0 -> {
                    LiveSeedersResult(
                        seeders = dhtPeers,
                        leechers = -1,
                        source = "DHT",
                        isPeersOnly = true,
                        isCappedAtAnnounceLimit = false,
                    )
                }
                bestTru != null -> {
                    LiveSeedersResult(
                        seeders = 0,
                        leechers = 0,
                        completed = bestTru.completed,
                        source = bestTru.host,
                        isPeersOnly = false,
                    )
                }
                bestOther != null -> {
                    LiveSeedersResult(
                        seeders = 0,
                        leechers = 0,
                        completed = bestOther.completed,
                        source = bestOther.host,
                        isPeersOnly = false,
                    )
                }
                else -> {
                    LiveSeedersResult(
                        seeders = 0,
                        leechers = 0,
                        error = "Трекеры и DHT не ответили (попробуйте начать скачивание напрямую)",
                    )
                }
            }
        }
    }

    private fun isTruTracker(url: String): Boolean {
        val host = runCatching { URI.create(url).host }.getOrNull().orEmpty()
        return host.endsWith("t-ru.org", ignoreCase = true)
    }

    private fun normalizeTrackerKey(url: String): String =
        url.substringBefore('?').lowercase().trimEnd('/')

    private fun extractInfoHashHex(magnetUri: String): String? {
        val match = Regex("urn:btih:([A-Fa-f0-9]{40})", RegexOption.IGNORE_CASE).find(magnetUri)
        if (match != null) return match.groupValues[1].lowercase()
        val base32Match = Regex("urn:btih:([A-Z2-7]{32})", RegexOption.IGNORE_CASE).find(magnetUri)
        if (base32Match != null) {
            return decodeBase32ToHex(base32Match.groupValues[1])
        }
        return null
    }

    private fun extractTrackers(magnetUri: String): List<String> {
        val list = mutableListOf<String>()
        val matches = Regex("[?&]tr=([^&]+)").findAll(magnetUri)
        for (m in matches) {
            runCatching {
                URLDecoder.decode(m.groupValues[1], "UTF-8")
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { list.add(it) }
        }
        return list
    }

    private fun scrapeHttpTracker(announceUrl: String, hashBytes: ByteArray): TrackerProbe? {
        if (isTruTracker(announceUrl)) return null
        val scrapeUrl = buildScrapeUrl(announceUrl, hashBytes) ?: return null
        val host = runCatching { URI.create(announceUrl).host }.getOrNull() ?: announceUrl
        return runCatching {
            val req = Request.Builder()
                .url(scrapeUrl)
                .header("User-Agent", "qBittorrent/4.6.5")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body.bytes()
                parseHttpScrapeResponse(host, body)
            }
        }.getOrNull()
    }

    private fun announceHttpTracker(announceUrl: String, hashBytes: ByteArray): TrackerProbe? {
        val sep = if (announceUrl.contains('?')) "&" else "?"
        val encodedHash = percentEncodeBytes(hashBytes)
        val suffix = (100000000000L..999999999999L).random()
        val port = (40000..64000).random()
        val url = "$announceUrl${sep}info_hash=$encodedHash&peer_id=-qB4650-$suffix&port=$port&uploaded=0&downloaded=0&left=1&compact=1&numwant=50"
        val host = runCatching { URI.create(announceUrl).host }.getOrNull() ?: announceUrl
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "qBittorrent/4.6.5")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body.bytes()
                val text = String(body, StandardCharsets.ISO_8859_1)
                if (text.contains("failure reason")) return@runCatching null
                val complete = Regex("8:completei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull()
                val incomplete = Regex("10:incompletei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull()
                if (complete != null) {
                    TrackerProbe(
                        host = host,
                        seeders = complete,
                        leechers = incomplete ?: 0,
                        isPeersOnly = false,
                    )
                } else {
                    val peersMatch = Regex("5:peers(\\d+):").find(text)
                    val peerBytes = peersMatch?.groupValues?.get(1)?.toIntOrNull() ?: return@runCatching null
                    val peerCount = peerBytes / 6
                    TrackerProbe(
                        host = host,
                        seeders = peerCount,
                        leechers = -1,
                        isPeersOnly = true,
                    )
                }
            }
        }.getOrNull()
    }

    private fun percentEncodeBytes(bytes: ByteArray): String = buildString {
        for (b in bytes) {
            append('%')
            append(String.format("%02x", b.toInt() and 0xFF))
        }
    }

    private fun buildScrapeUrl(announceUrl: String, hashBytes: ByteArray): String? {
        val idx = announceUrl.lastIndexOf('/')
        if (idx < 0) return null
        val tail = announceUrl.substring(idx + 1)
        if (!tail.startsWith("announce") && !tail.startsWith("ann")) return null
        val scrapeBase = announceUrl.substring(0, idx + 1) +
            if (tail.startsWith("announce")) tail.replaceFirst("announce", "scrape") else "scrape"
        val sep = if (scrapeBase.contains('?')) "&" else "?"
        return "$scrapeBase${sep}info_hash=${percentEncodeBytes(hashBytes)}"
    }

    private fun parseHttpScrapeResponse(host: String, data: ByteArray): TrackerProbe? {
        val text = String(data, StandardCharsets.ISO_8859_1)
        val complete = Regex("8:completei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val incomplete = Regex("10:incompletei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val downloaded = Regex("10:downloadedi(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return TrackerProbe(host = host, seeders = complete, leechers = incomplete, completed = downloaded)
    }

    private fun scrapeUdpTracker(trackerUrl: String, hashBytes: ByteArray): TrackerProbe? {
        return runCatching {
            val uri = URI(trackerUrl)
            val host = uri.host ?: return@runCatching null
            val port = if (uri.port > 0) uri.port else 80
            val address = InetAddress.getByName(host)

            DatagramSocket().use { socket ->
                socket.soTimeout = 2500
                val tx1 = Random.nextInt()

                val req1 = ByteBuffer.allocate(16)
                    .putLong(0x41727101980L)
                    .putInt(0)
                    .putInt(tx1)
                    .array()
                socket.send(DatagramPacket(req1, req1.size, address, port))

                val resp1Buf = ByteArray(16)
                val pkt1 = DatagramPacket(resp1Buf, resp1Buf.size)
                socket.receive(pkt1)
                val bb1 = ByteBuffer.wrap(resp1Buf)
                if (bb1.int != 0 || bb1.int != tx1) return@runCatching null
                val connId = bb1.long

                val tx2 = Random.nextInt()
                val req2 = ByteBuffer.allocate(36)
                    .putLong(connId)
                    .putInt(2)
                    .putInt(tx2)
                    .put(hashBytes)
                    .array()
                socket.send(DatagramPacket(req2, req2.size, address, port))

                val resp2Buf = ByteArray(20)
                val pkt2 = DatagramPacket(resp2Buf, resp2Buf.size)
                socket.receive(pkt2)
                if (pkt2.length < 20) return@runCatching null
                val bb2 = ByteBuffer.wrap(resp2Buf)
                if (bb2.int != 2 || bb2.int != tx2) return@runCatching null
                val seeders = bb2.int
                val completed = bb2.int
                val leechers = bb2.int
                TrackerProbe(host = host, seeders = seeders, leechers = leechers, completed = completed)
            }
        }.getOrNull()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun decodeBase32ToHex(base32: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bitsLeft = 0
        val out = mutableListOf<Byte>()
        for (ch in base32.uppercase()) {
            val v = alphabet.indexOf(ch)
            if (v < 0) continue
            buffer = (buffer shl 5) or v
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.add(((buffer shr (bitsLeft - 8)) and 0xFF).toByte())
                bitsLeft -= 8
            }
        }
        return out.joinToString("") { "%02x".format(it) }
    }
}
