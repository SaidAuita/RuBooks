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
 * Checks live availability via parallel HTTP scrape/announce, public UDP trackers (BEP-15),
 * and libtorrent DHT peer lookup (`dhtGetPeers`) when trackers are blocked or scrape is disabled.
 */
class SeederChecker(
    private val dhtPeerLookup: suspend (hashHex: String) -> Int = { 0 },
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    private val defaultTrackers = listOf(
        "http://bt.t-ru.org/ann",
        "http://bt2.t-ru.org/ann",
        "http://bt3.t-ru.org/ann",
        "http://bt4.t-ru.org/ann",
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
    )

    suspend fun checkMagnetSeeders(magnetUri: String): LiveSeedersResult = withContext(Dispatchers.IO) {
        val hashHex = extractInfoHashHex(magnetUri)
            ?: return@withContext LiveSeedersResult(0, 0, error = "Не найден info_hash в magnet-ссылке")

        val hashBytes = hexToBytes(hashHex)
        val trackers = (extractTrackers(magnetUri) + defaultTrackers).distinct()

        coroutineScope {
            val dhtDeferred = async { runCatching { dhtPeerLookup(hashHex) }.getOrDefault(0) }
            val trackerJobs = trackers.map { tracker ->
                async {
                    val res = when {
                        tracker.startsWith("http://", ignoreCase = true) ||
                            tracker.startsWith("https://", ignoreCase = true) -> {
                            scrapeHttpTracker(tracker, hashBytes) ?: announceHttpTracker(tracker, hashBytes)
                        }
                        tracker.startsWith("udp://", ignoreCase = true) -> {
                            scrapeUdpTracker(tracker, hashBytes)
                        }
                        else -> null
                    }
                    if (res != null) (URI.create(tracker).host ?: tracker) to res else null
                }
            }

            val trackerResults = trackerJobs.awaitAll().filterNotNull()
            val dhtPeers = dhtDeferred.await()

            val bestTracker = trackerResults.maxByOrNull { it.second.first }
            when {
                bestTracker != null && (bestTracker.second.first > 0 || bestTracker.second.second > 0) -> {
                    LiveSeedersResult(
                        seeders = bestTracker.second.first,
                        leechers = bestTracker.second.second,
                        completed = bestTracker.second.third,
                        source = bestTracker.first,
                    )
                }
                dhtPeers > 0 -> {
                    LiveSeedersResult(
                        seeders = dhtPeers,
                        leechers = 0,
                        source = "DHT",
                    )
                }
                bestTracker != null -> {
                    LiveSeedersResult(
                        seeders = bestTracker.second.first,
                        leechers = bestTracker.second.second,
                        completed = bestTracker.second.third,
                        source = bestTracker.first,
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

    private fun scrapeHttpTracker(announceUrl: String, hashBytes: ByteArray): Triple<Int, Int, Int>? {
        val scrapeUrl = buildScrapeUrl(announceUrl, hashBytes) ?: return null
        return runCatching {
            val req = Request.Builder()
                .url(scrapeUrl)
                .header("User-Agent", "qBittorrent/4.6.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body.bytes()
                parseHttpScrapeResponse(body)
            }
        }.getOrNull()
    }

    private fun announceHttpTracker(announceUrl: String, hashBytes: ByteArray): Triple<Int, Int, Int>? {
        val sep = if (announceUrl.contains('?')) "&" else "?"
        val encodedHash = percentEncodeBytes(hashBytes)
        val url = "$announceUrl${sep}info_hash=$encodedHash&peer_id=-RB1050-123456789012&port=6881&uploaded=0&downloaded=0&left=1&compact=1&numwant=50"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "qBittorrent/4.6.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body.bytes()
                val text = String(body, StandardCharsets.ISO_8859_1)
                if (text.contains("failure reason")) return@runCatching null
                val complete = Regex("8:completei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull()
                val incomplete = Regex("10:incompletei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (complete != null) {
                    Triple(complete, incomplete, 0)
                } else {
                    val peersMatch = Regex("5:peers(\\d+):").find(text)
                    val peerBytes = peersMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    if (peerBytes > 0) Triple(peerBytes / 6, 0, 0) else null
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

    private fun parseHttpScrapeResponse(data: ByteArray): Triple<Int, Int, Int>? {
        val text = String(data, StandardCharsets.ISO_8859_1)
        val complete = Regex("8:completei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val incomplete = Regex("10:incompletei(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val downloaded = Regex("10:downloadedi(\\d+)e").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return Triple(complete, incomplete, downloaded)
    }

    private fun scrapeUdpTracker(trackerUrl: String, hashBytes: ByteArray): Triple<Int, Int, Int>? {
        return runCatching {
            val uri = URI(trackerUrl)
            val host = uri.host ?: return@runCatching null
            val port = if (uri.port > 0) uri.port else 80
            val address = InetAddress.getByName(host)

            DatagramSocket().use { socket ->
                socket.soTimeout = 3000
                val tx1 = Random.nextInt()

                // 1. Connect request (BEP-15)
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

                // 2. Scrape request
                val tx2 = Random.nextInt()
                val req2 = ByteBuffer.allocate(36)
                    .putLong(connId)
                    .putInt(2) // scrape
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
                Triple(seeders, leechers, completed)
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
