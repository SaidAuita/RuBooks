package com.rubooks.app.player

import club.minnced.opus.util.OpusLibrary
import com.rubooks.app.DesktopPaths
import com.rubooks.app.data.diagnostics.AppDebugLog
import javafx.application.Platform
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.util.Duration
import org.gagravarr.opus.OpusAudioData
import org.gagravarr.opus.OpusFile
import org.jaudiotagger.audio.AudioFileIO
import org.jflac.FLACDecoder
import org.jflac.PCMProcessor
import org.jflac.metadata.StreamInfo
import org.jflac.util.ByteData
import tomp2p.opuswrapper.Opus
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.ShortBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * Гибридный аудиодвижок для Windows 11:
 * 1) JavaFX MediaPlayer (Windows 11 Media Foundation) — аппаратное декодирование .mp3, .m4b, .m4a, .aac, .mp4, .wav,
 *    HTTP Range стриминг по SMB, сохранение тембра при скорости 0.5x..3.0x.
 * 2) Pure-JVM + Native Opus PCM движок с SonicTimeStretcher — для .opus, .ogg, .flac и любых нестандартных контейнеров
 *    (с автоматическим подхватом локального ffmpeg.exe при необходимости).
 */
class DesktopAudioEngine(
    private val smbStreamServer: DesktopSmbStreamServer,
    private val onAutoTrackEnded: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private enum class ActiveBackend { NONE, JAVAFX, PCM }

    private val lock = Any()
    @Volatile
    private var activeBackend: ActiveBackend = ActiveBackend.NONE
    @Volatile
    private var fxPlayer: MediaPlayer? = null

    @Volatile
    private var currentPathOrUri: String = ""
    @Volatile
    private var isPlayingFlag: Boolean = false
    @Volatile
    private var isBufferingFlag: Boolean = false
    @Volatile
    private var speedVal: Float = 1.0f
    @Volatile
    private var volumeVal: Int = 85

    private val positionMsRef = AtomicLong(0L)
    private val durationMsRef = AtomicLong(0L)
    private val bufferedMsRef = AtomicLong(0L)
    @Volatile
    private var pendingPausedSeekMs: Long = -1L

    // PCM worker thread state
    private var pcmThread: Thread? = null
    private val pcmStopRequested = AtomicBoolean(false)
    @Volatile
    private var pcmPaused: Boolean = false
    private val pcmSeekTargetMs = AtomicLong(-1L)

    val isPlaying: Boolean get() = isPlayingFlag
    val isBuffering: Boolean get() = isBufferingFlag
    val currentPositionMs: Long get() = positionMsRef.get().coerceAtLeast(0L)
    val durationMs: Long get() = durationMsRef.get().coerceAtLeast(0L)
    val bufferedPositionMs: Long get() = bufferedMsRef.get().coerceAtLeast(0L)
    val playbackSpeed: Float get() = speedVal
    val volumePercent: Int get() = volumeVal

    fun loadAndPrepare(
        pathOrUri: String,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) {
        stopInternal()
        currentPathOrUri = pathOrUri
        val safeStart = startPositionMs.coerceAtLeast(0L)
        positionMsRef.set(safeStart)
        pendingPausedSeekMs = if (!autoPlay && safeStart > 0L) safeStart else -1L
        durationMsRef.set(0L)
        bufferedMsRef.set(0L)
        isPlayingFlag = false
        isBufferingFlag = true

        val isSmb = pathOrUri.startsWith("rubooks-smb://", ignoreCase = true)
        val ext = extractExtension(pathOrUri)

        // Форматы Opus / Ogg / FLAC / WMA сразу направляем в PCM-движок с Sonic
        val preferPcm = ext in setOf("opus", "ogg", "oga", "flac", "wma", "ape")
        if (!preferPcm && ensureJavaFxStarted()) {
            val mediaUrl = if (isSmb) {
                smbStreamServer.registerSmbUri(pathOrUri)
            } else {
                val f = File(pathOrUri)
                if (!f.exists()) {
                    isBufferingFlag = false
                    onError("Аудиофайл не найден: ${f.absolutePath}")
                    return
                }
                f.toURI().toString()
            }
            startJavaFxPlayback(
                mediaUrl = mediaUrl,
                originalPathOrUri = pathOrUri,
                startPosMs = startPositionMs.coerceAtLeast(0L),
                autoPlay = autoPlay,
            )
        } else {
            startPcmPlayback(
                pathOrUri = pathOrUri,
                startPosMs = startPositionMs.coerceAtLeast(0L),
                autoPlay = autoPlay,
            )
        }
    }

    fun play() {
        when (activeBackend) {
            ActiveBackend.JAVAFX -> {
                val p = fxPlayer ?: return
                val seekBeforePlay = pendingPausedSeekMs
                pendingPausedSeekMs = -1L
                isPlayingFlag = true
                Platform.runLater {
                    runCatching {
                        if (seekBeforePlay >= 0L) {
                            p.seek(Duration.millis(seekBeforePlay.toDouble()))
                        }
                        p.rate = speedVal.toDouble().coerceIn(0.5, 3.0)
                        p.volume = (volumeVal / 100.0).coerceIn(0.0, 1.0)
                        p.play()
                    }
                }
            }
            ActiveBackend.PCM -> {
                if (pendingPausedSeekMs >= 0L) {
                    pcmSeekTargetMs.set(pendingPausedSeekMs)
                    pendingPausedSeekMs = -1L
                }
                pcmPaused = false
                isPlayingFlag = true
            }
            ActiveBackend.NONE -> {
                if (currentPathOrUri.isNotBlank()) {
                    val resumePos = if (pendingPausedSeekMs >= 0L) pendingPausedSeekMs else positionMsRef.get()
                    pendingPausedSeekMs = -1L
                    loadAndPrepare(currentPathOrUri, resumePos, autoPlay = true)
                }
            }
        }
    }

    fun pause() {
        isPlayingFlag = false
        when (activeBackend) {
            ActiveBackend.JAVAFX -> {
                val p = fxPlayer ?: return
                Platform.runLater { runCatching { p.pause() } }
            }
            ActiveBackend.PCM -> {
                pcmPaused = true
            }
            ActiveBackend.NONE -> Unit
        }
    }

    fun seekTo(targetMs: Long) {
        val clamped = targetMs.coerceAtLeast(0L)
        val dur = durationMsRef.get()
        val bounded = if (dur > 0L) clamped.coerceAtMost(dur) else clamped
        positionMsRef.set(bounded)
        if (!isPlayingFlag) {
            pendingPausedSeekMs = bounded
        }
        when (activeBackend) {
            ActiveBackend.JAVAFX -> {
                val p = fxPlayer ?: return
                Platform.runLater {
                    runCatching { p.seek(Duration.millis(bounded.toDouble())) }
                }
            }
            ActiveBackend.PCM -> {
                pcmSeekTargetMs.set(bounded)
            }
            ActiveBackend.NONE -> Unit
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        speedVal = clamped
        if (activeBackend == ActiveBackend.JAVAFX) {
            val p = fxPlayer ?: return
            Platform.runLater {
                runCatching { p.rate = clamped.toDouble() }
            }
        }
    }

    fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        volumeVal = clamped
        if (activeBackend == ActiveBackend.JAVAFX) {
            val p = fxPlayer ?: return
            Platform.runLater {
                runCatching { p.volume = (clamped / 100.0).coerceIn(0.0, 1.0) }
            }
        }
    }

    fun pollPosition() {
        if (activeBackend == ActiveBackend.JAVAFX) {
            val p = fxPlayer ?: return
            runCatching {
                val pausedTarget = pendingPausedSeekMs
                val cur = if (!isPlayingFlag && pausedTarget >= 0L) {
                    pausedTarget
                } else {
                    p.currentTime?.toMillis()?.toLong() ?: 0L
                }
                if (cur >= 0L && (!isBufferingFlag || cur > 0L)) {
                    positionMsRef.set(cur)
                }
                val total = p.totalDuration?.takeIf { !it.isUnknown && !it.isIndefinite }?.toMillis()?.toLong() ?: 0L
                if (total > 0L) {
                    durationMsRef.set(total)
                }
                val buf = p.bufferProgressTime?.takeIf { !it.isUnknown && !it.isIndefinite }?.toMillis()?.toLong() ?: cur
                bufferedMsRef.set(buf.coerceAtLeast(cur))
            }
        }
    }

    fun stop() {
        stopInternal()
    }

    private fun stopInternal() = synchronized(lock) {
        isPlayingFlag = false
        isBufferingFlag = false
        val oldFx = fxPlayer
        fxPlayer = null
        if (oldFx != null) {
            Platform.runLater {
                runCatching {
                    oldFx.stop()
                    oldFx.dispose()
                }
            }
        }
        pcmStopRequested.set(true)
        pcmPaused = false
        pcmThread?.let { t ->
            t.interrupt()
            runCatching { t.join(400L) }
        }
        pcmThread = null
        activeBackend = ActiveBackend.NONE
    }

    private fun startJavaFxPlayback(
        mediaUrl: String,
        originalPathOrUri: String,
        startPosMs: Long,
        autoPlay: Boolean,
    ) {
        activeBackend = ActiveBackend.JAVAFX
        isPlayingFlag = autoPlay
        Platform.runLater {
            try {
                val media = Media(mediaUrl)
                val player = MediaPlayer(media)
                fxPlayer = player
                player.volume = (volumeVal / 100.0).coerceIn(0.0, 1.0)

                player.setOnReady {
                    if (fxPlayer !== player) return@setOnReady
                    val total = player.totalDuration?.takeIf { !it.isUnknown && !it.isIndefinite }?.toMillis()?.toLong() ?: 0L
                    if (total > 0L) durationMsRef.set(total)
                    if (startPosMs > 0L) {
                        runCatching { player.seek(Duration.millis(startPosMs.toDouble())) }
                        positionMsRef.set(startPosMs)
                    }
                    player.rate = speedVal.toDouble().coerceIn(0.5, 3.0)
                    isBufferingFlag = false
                    if (isPlayingFlag) {
                        player.play()
                    } else {
                        player.pause()
                    }
                }

                player.setOnStalled {
                    if (fxPlayer === player) isBufferingFlag = true
                }

                player.setOnPlaying {
                    if (fxPlayer === player) {
                        isBufferingFlag = false
                        isPlayingFlag = true
                    }
                }

                player.setOnPaused {
                    if (fxPlayer === player) isPlayingFlag = false
                }

                player.setOnEndOfMedia {
                    if (fxPlayer === player) {
                        isPlayingFlag = false
                        onAutoTrackEnded()
                    }
                }

                player.setOnError {
                    if (fxPlayer !== player) return@setOnError
                    val errMsg = player.error?.message ?: media.error?.message ?: "Media Foundation error"
                    AppDebugLog.w("DesktopAudio", "JavaFX Media fallback to PCM for $originalPathOrUri: $errMsg")
                    val resumePos = positionMsRef.get().coerceAtLeast(startPosMs)
                    val shouldPlay = isPlayingFlag
                    runCatching {
                        player.stop()
                        player.dispose()
                    }
                    if (fxPlayer === player) {
                        fxPlayer = null
                        startPcmPlayback(originalPathOrUri, resumePos, shouldPlay)
                    }
                }
            } catch (t: Throwable) {
                AppDebugLog.w("DesktopAudio", "JavaFX Media init fallback to PCM: ${t.message}")
                startPcmPlayback(originalPathOrUri, startPosMs, autoPlay)
            }
        }
    }

    private fun startPcmPlayback(
        pathOrUri: String,
        startPosMs: Long,
        autoPlay: Boolean,
    ) {
        synchronized(lock) {
            activeBackend = ActiveBackend.PCM
            pcmStopRequested.set(false)
            pcmPaused = !autoPlay
            pcmSeekTargetMs.set(-1L)
            isPlayingFlag = autoPlay
            isBufferingFlag = true

            val worker = Thread(
                {
                    runPcmWorker(pathOrUri, startPosMs)
                },
                "RuBooks-PcmAudioPlayer",
            ).apply { isDaemon = true }
            pcmThread = worker
            worker.start()
        }
    }

    private fun runPcmWorker(pathOrUri: String, initialPosMs: Long) {
        val localFile = if (pathOrUri.startsWith("rubooks-smb://", ignoreCase = true)) {
            smbStreamServer.materializeToTempFile(pathOrUri, DesktopPaths.cacheDir)
        } else {
            File(pathOrUri)
        }
        if (localFile == null || !localFile.exists() || !localFile.isFile) {
            isBufferingFlag = false
            isPlayingFlag = false
            if (!pcmStopRequested.get()) {
                onError("Не удалось открыть аудиофайл для воспроизведения")
            }
            return
        }

        // Читаем длительность через JAudioTagger (работает для Opus, Ogg, FLAC, MP3, M4B)
        val detectedDurMs = detectDurationMs(localFile)
        if (detectedDurMs > 0L) {
            durationMsRef.set(detectedDurMs)
            bufferedMsRef.set(detectedDurMs)
        }

        val ext = localFile.extension.lowercase()
        var currentSeekMs = initialPosMs.coerceAtLeast(0L)

        while (!pcmStopRequested.get()) {
            pcmSeekTargetMs.set(-1L)
            val completedNaturally = try {
                when {
                    ext == "opus" -> playOpusFile(localFile, currentSeekMs)
                    ext == "flac" -> playFlacFile(localFile, currentSeekMs)
                    findFfmpegExecutable() != null && ext !in setOf("ogg", "oga", "mp3", "wav") ->
                        playViaFfmpegPipe(localFile, currentSeekMs)
                    else -> playViaJavaSoundSpi(localFile, currentSeekMs)
                }
            } catch (t: Throwable) {
                if (pcmStopRequested.get()) return
                val ff = findFfmpegExecutable()
                if (ff != null) {
                    try {
                        playViaFfmpegPipe(localFile, currentSeekMs)
                    } catch (e2: Throwable) {
                        isBufferingFlag = false
                        isPlayingFlag = false
                        onError("Ошибка декодирования «${localFile.name}»: ${e2.message ?: t.message}")
                        return
                    }
                } else {
                    isBufferingFlag = false
                    isPlayingFlag = false
                    onError("Формат «${localFile.extension}» не удалось декодировать: ${t.message}")
                    return
                }
            }

            if (pcmStopRequested.get()) return
            val pendingSeek = pcmSeekTargetMs.getAndSet(-1L)
            if (pendingSeek >= 0L) {
                currentSeekMs = pendingSeek
                continue
            }
            if (completedNaturally) {
                isPlayingFlag = false
                onAutoTrackEnded()
            }
            return
        }
    }

    private fun openPcmLine(sampleRate: Int, channels: Int): SourceDataLine {
        val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val line = AudioSystem.getLine(info) as SourceDataLine
        line.open(format, sampleRate * channels * 2 / 4) // ~250 мс буфер низкой задержки
        line.start()
        return line
    }

    private fun writeShortPcmToLine(
        line: SourceDataLine,
        stretcher: SonicTimeStretcher,
        pcmShorts: ShortArray,
        sampleCount: Int,
        outByteScratch: ByteArray,
    ): Boolean {
        while (pcmPaused && !pcmStopRequested.get() && pcmSeekTargetMs.get() < 0L) {
            Thread.sleep(30L)
        }
        if (pcmStopRequested.get() || pcmSeekTargetMs.get() >= 0L) return false

        val gain = (volumeVal.coerceIn(0, 100) / 100.0f)
        val stretched = stretcher.processInterleaved(pcmShorts, sampleCount, speedVal, gain)
        if (stretched.isEmpty()) return true

        var offsetSamples = 0
        while (offsetSamples < stretched.size) {
            if (pcmStopRequested.get() || pcmSeekTargetMs.get() >= 0L) return false
            val maxSamplesPerChunk = outByteScratch.size / 2
            val chunkSamples = minOf(maxSamplesPerChunk, stretched.size - offsetSamples)
            var b = 0
            for (i in 0 until chunkSamples) {
                val s = stretched[offsetSamples + i].toInt()
                outByteScratch[b++] = (s and 0xFF).toByte()
                outByteScratch[b++] = ((s shr 8) and 0xFF).toByte()
            }
            line.write(outByteScratch, 0, chunkSamples * 2)
            offsetSamples += chunkSamples
        }
        return true
    }

    private fun playOpusFile(file: File, startMs: Long): Boolean {
        ensureOpusNativeLoaded()
        val sampleRate = 48_000
        val channels = 2
        val errBuf = IntBuffer.allocate(1)
        val decoder = Opus.INSTANCE.opus_decoder_create(sampleRate, channels, errBuf)
            ?: error("Не удалось инициализировать декодер Opus (err=${errBuf.get(0)})")
        val line = openPcmLine(sampleRate, channels)
        val stretcher = SonicTimeStretcher(sampleRate, channels)
        val decodeBuf = ShortBuffer.allocate(5760 * channels)
        val outScratch = ByteArray(32 * 1024)

        try {
            OpusFile(file).use { opusFile ->
                isBufferingFlag = false
                var decodedFramesTotal = 0L
                val targetStartFrame = (startMs * sampleRate) / 1000L

                while (!pcmStopRequested.get()) {
                    if (pcmSeekTargetMs.get() >= 0L) return false
                    val packet: OpusAudioData = opusFile.nextAudioPacket ?: break
                    val data = packet.data ?: continue
                    if (data.isEmpty()) continue
                    decodeBuf.clear()
                    val frames = Opus.INSTANCE.opus_decode(decoder, data, data.size, decodeBuf, 5760, 0)
                    if (frames <= 0) continue

                    val prevFrames = decodedFramesTotal
                    decodedFramesTotal += frames
                    if (decodedFramesTotal <= targetStartFrame) {
                        continue
                    }

                    val curMs = (decodedFramesTotal * 1000L) / sampleRate
                    positionMsRef.set(curMs)
                    if (curMs > durationMsRef.get()) durationMsRef.set(curMs)

                    val skipInPacket = if (prevFrames < targetStartFrame) (targetStartFrame - prevFrames).toInt() else 0
                    val validFrames = (frames - skipInPacket).coerceAtLeast(0)
                    if (validFrames <= 0) continue

                    val samples = ShortArray(validFrames * channels)
                    decodeBuf.position(skipInPacket * channels)
                    decodeBuf.get(samples, 0, samples.size)
                    if (!writeShortPcmToLine(line, stretcher, samples, samples.size, outScratch)) {
                        return false
                    }
                }
            }
            line.drain()
            return !pcmStopRequested.get() && pcmSeekTargetMs.get() < 0L
        } finally {
            runCatching { line.stop(); line.close() }
            runCatching { Opus.INSTANCE.opus_decoder_destroy(decoder) }
        }
    }

    private fun playFlacFile(file: File, startMs: Long): Boolean {
        var line: SourceDataLine? = null
        var stretcher: SonicTimeStretcher? = null
        var sampleRate = 44_100
        var channels = 2
        var bitsPerSample = 16
        var totalSamplesDecoded = 0L
        var targetStartSample = 0L
        val outScratch = ByteArray(32 * 1024)
        var aborted = false

        try {
            FileInputStream(file).buffered(64 * 1024).use { fis ->
                val decoder = FLACDecoder(fis)
                decoder.addPCMProcessor(
                    object : PCMProcessor {
                        override fun processStreamInfo(info: StreamInfo) {
                            sampleRate = info.sampleRate.coerceAtLeast(8000)
                            channels = info.channels.coerceIn(1, 2)
                            bitsPerSample = info.bitsPerSample
                            targetStartSample = (startMs * sampleRate) / 1000L
                            if (info.totalSamples > 0L) {
                                val dur = (info.totalSamples * 1000L) / sampleRate
                                durationMsRef.set(dur)
                                bufferedMsRef.set(dur)
                            }
                            line = openPcmLine(sampleRate, channels)
                            stretcher = SonicTimeStretcher(sampleRate, channels)
                            isBufferingFlag = false
                        }

                        override fun processPCM(pcm: ByteData) {
                            if (aborted || pcmStopRequested.get() || pcmSeekTargetMs.get() >= 0L) {
                                aborted = true
                                throw InterruptedException("Stop/Seek requested")
                            }
                            val activeLine = line ?: return
                            val activeStretcher = stretcher ?: return
                            val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(2)
                            val frameBytes = bytesPerSample * channels
                            val frames = pcm.len / frameBytes
                            val prevSample = totalSamplesDecoded
                            totalSamplesDecoded += frames
                            if (totalSamplesDecoded <= targetStartSample) return

                            positionMsRef.set((totalSamplesDecoded * 1000L) / sampleRate)
                            val skipFrames = if (prevSample < targetStartSample) (targetStartSample - prevSample).toInt() else 0
                            val validFrames = (frames - skipFrames).coerceAtLeast(0)
                            if (validFrames <= 0) return

                            val raw = pcm.data
                            val shorts = ShortArray(validFrames * channels)
                            var outIdx = 0
                            for (f in skipFrames until frames) {
                                for (c in 0 until channels) {
                                    val base = (f * channels + c) * bytesPerSample
                                    val sample16 = if (bytesPerSample >= 3) {
                                        // 24-bit little-endian -> 16-bit
                                        ((raw[base + 2].toInt() shl 8) or (raw[base + 1].toInt() and 0xFF)).toShort()
                                    } else {
                                        ((raw[base + 1].toInt() shl 8) or (raw[base].toInt() and 0xFF)).toShort()
                                    }
                                    shorts[outIdx++] = sample16
                                }
                            }
                            if (!writeShortPcmToLine(activeLine, activeStretcher, shorts, outIdx, outScratch)) {
                                aborted = true
                                throw InterruptedException("Stop/Seek requested")
                            }
                        }
                    },
                )
                runCatching { decoder.decode() }.onFailure { err ->
                    if (!aborted && err !is InterruptedException) throw err
                }
            }
            if (!aborted) {
                line?.drain()
            }
            return !aborted && !pcmStopRequested.get() && pcmSeekTargetMs.get() < 0L
        } finally {
            runCatching { line?.stop(); line?.close() }
        }
    }

    private fun playViaJavaSoundSpi(file: File, startMs: Long): Boolean {
        AudioSystem.getAudioInputStream(BufferedInputStream(FileInputStream(file), 64 * 1024)).use { rawIn ->
            val baseFmt = rawIn.format
            val sampleRate = (if (baseFmt.sampleRate > 0f) baseFmt.sampleRate.toInt() else 44_100).coerceAtLeast(8000)
            val channels = (if (baseFmt.channels in 1..2) baseFmt.channels else 2)
            val pcmFmt = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate.toFloat(),
                16,
                channels,
                channels * 2,
                sampleRate.toFloat(),
                false,
            )
            AudioSystem.getAudioInputStream(pcmFmt, rawIn).use { pcmIn ->
                val line = openPcmLine(sampleRate, channels)
                val stretcher = SonicTimeStretcher(sampleRate, channels)
                val byteBuf = ByteArray(16 * 1024)
                val shortBuf = ShortArray(8 * 1024)
                val outScratch = ByteArray(32 * 1024)
                val bytesPerSec = sampleRate.toLong() * channels * 2L
                val targetSkipBytes = ((startMs * bytesPerSec) / 1000L) and -4L
                var totalBytesRead = 0L

                try {
                    isBufferingFlag = false
                    while (!pcmStopRequested.get()) {
                        if (pcmSeekTargetMs.get() >= 0L) return false
                        val read = pcmIn.read(byteBuf)
                        if (read < 0) break
                        if (read == 0) continue
                        val prevBytes = totalBytesRead
                        totalBytesRead += read
                        if (totalBytesRead <= targetSkipBytes) continue

                        positionMsRef.set((totalBytesRead * 1000L) / bytesPerSec)
                        val skipBytes = if (prevBytes < targetSkipBytes) (targetSkipBytes - prevBytes).toInt() and -2 else 0
                        val validBytes = (read - skipBytes) and -2
                        if (validBytes <= 0) continue

                        val samplesCount = validBytes / 2
                        ByteBuffer.wrap(byteBuf, skipBytes, validBytes)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .asShortBuffer()
                            .get(shortBuf, 0, samplesCount)
                        if (!writeShortPcmToLine(line, stretcher, shortBuf, samplesCount, outScratch)) {
                            return false
                        }
                    }
                    line.drain()
                    return !pcmStopRequested.get() && pcmSeekTargetMs.get() < 0L
                } finally {
                    runCatching { line.stop(); line.close() }
                }
            }
        }
    }

    private fun playViaFfmpegPipe(file: File, startMs: Long): Boolean {
        val ffmpeg = findFfmpegExecutable() ?: error("ffmpeg.exe not found")
        val sampleRate = 48_000
        val channels = 2
        val args = buildList {
            add(ffmpeg)
            add("-hide_banner")
            add("-loglevel")
            add("error")
            if (startMs > 0L) {
                add("-ss")
                add("%.3f".format(java.util.Locale.US, startMs / 1000.0))
            }
            add("-i")
            add(file.absolutePath)
            add("-vn")
            add("-f")
            add("s16le")
            add("-acodec")
            add("pcm_s16le")
            add("-ar")
            add(sampleRate.toString())
            add("-ac")
            add(channels.toString())
            add("pipe:1")
        }
        val proc = ProcessBuilder(args).redirectErrorStream(false).start()
        val line = openPcmLine(sampleRate, channels)
        val stretcher = SonicTimeStretcher(sampleRate, channels)
        val byteBuf = ByteArray(16 * 1024)
        val shortBuf = ShortArray(8 * 1024)
        val outScratch = ByteArray(32 * 1024)
        val bytesPerSec = sampleRate.toLong() * channels * 2L
        var streamBytes = 0L

        try {
            isBufferingFlag = false
            proc.inputStream.use { inp ->
                var carryByte = -1
                while (!pcmStopRequested.get()) {
                    if (pcmSeekTargetMs.get() >= 0L) {
                        proc.destroyForcibly()
                        return false
                    }
                    val writeOffset = if (carryByte >= 0) {
                        byteBuf[0] = carryByte.toByte()
                        1
                    } else {
                        0
                    }
                    val read = inp.read(byteBuf, writeOffset, byteBuf.size - writeOffset)
                    if (read < 0) break
                    val totalAvail = writeOffset + read
                    if (totalAvail < 2) {
                        carryByte = if (totalAvail == 1) (byteBuf[0].toInt() and 0xFF) else -1
                        continue
                    }
                    val alignedBytes = totalAvail and -2
                    carryByte = if (totalAvail > alignedBytes) (byteBuf[alignedBytes].toInt() and 0xFF) else -1
                    streamBytes += alignedBytes
                    positionMsRef.set(startMs + (streamBytes * 1000L) / bytesPerSec)

                    val sampleCount = alignedBytes / 2
                    ByteBuffer.wrap(byteBuf, 0, alignedBytes)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(shortBuf, 0, sampleCount)
                    if (!writeShortPcmToLine(line, stretcher, shortBuf, sampleCount, outScratch)) {
                        proc.destroyForcibly()
                        return false
                    }
                }
            }
            line.drain()
            return !pcmStopRequested.get() && pcmSeekTargetMs.get() < 0L
        } finally {
            runCatching { proc.destroyForcibly() }
            runCatching { line.stop(); line.close() }
        }
    }

    private fun detectDurationMs(file: File): Long = runCatching {
        val af = AudioFileIO.read(file)
        val precise = af.audioHeader?.preciseTrackLength ?: 0.0
        if (precise > 0.0) (precise * 1000.0).toLong() else (af.audioHeader?.trackLength ?: 0) * 1000L
    }.getOrDefault(0L)

    private fun extractExtension(pathOrUri: String): String {
        if (pathOrUri.startsWith("rubooks-smb://", ignoreCase = true)) {
            val name = android.net.Uri.parse(pathOrUri).getQueryParameter("name").orEmpty()
            if (name.contains('.')) return name.substringAfterLast('.').lowercase()
            val rel = com.rubooks.app.data.torrent.SmbStreamUri.parseRelativePath(pathOrUri).orEmpty()
            return rel.substringAfterLast('.', "").lowercase()
        }
        return pathOrUri.substringBefore('?').substringAfterLast('.', "").lowercase()
    }

    companion object {
        private val fxStarted = AtomicBoolean(false)
        private val fxFailed = AtomicBoolean(false)
        private val opusLoaded = AtomicBoolean(false)

        private fun ensureJavaFxStarted(): Boolean {
            if (fxStarted.get()) return true
            if (fxFailed.get()) return false
            return synchronized(this) {
                if (fxStarted.get()) return@synchronized true
                if (fxFailed.get()) return@synchronized false
                val latch = CountDownLatch(1)
                val ok = runCatching {
                    Platform.setImplicitExit(false)
                    Platform.startup { latch.countDown() }
                    latch.await(5, TimeUnit.SECONDS)
                    true
                }.recoverCatching { err ->
                    // Если JavaFX уже был запущен в JVM
                    if (err is IllegalStateException) true else throw err
                }.getOrDefault(false)
                if (ok) fxStarted.set(true) else fxFailed.set(true)
                ok
            }
        }

        private fun ensureOpusNativeLoaded() {
            if (opusLoaded.compareAndSet(false, true)) {
                runCatching { OpusLibrary.loadFromJar() }
            }
        }

        private fun findFfmpegExecutable(): String? {
            val adjacent = File(DesktopPaths.exeDirectory, "ffmpeg.exe")
            if (adjacent.isFile) return adjacent.absolutePath
            val common = File("C:\\ffmpeg\\bin\\ffmpeg.exe")
            if (common.isFile) return common.absolutePath
            val pathDirs = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
            for (d in pathDirs) {
                if (d.isBlank()) continue
                val f = File(d, "ffmpeg.exe")
                if (f.isFile) return f.absolutePath
            }
            return null
        }
    }
}
