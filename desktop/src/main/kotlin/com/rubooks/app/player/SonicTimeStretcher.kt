package com.rubooks.app.player

import kotlin.math.abs

/**
 * Алгоритм временного растяжения речи без изменения тембра (PICOLA / WSOLA — аналогичен Sonic в Android Media3 ExoPlayer).
 * Обеспечивает чистое ускорение и замедление речи (0.5x – 3.0x) для 16-bit PCM потоков (Opus, Ogg Vorbis, FLAC и др.).
 */
class SonicTimeStretcher(
    private val sampleRate: Int,
    private val channels: Int,
) {
    // Окно поиска основного тона речи (~20 мс, оптимально для дикторов аудиокниг 65..400 Гц)
    private val windowFrames: Int = ((sampleRate * 20) / 1000).coerceIn(256, 2048)
    private val halfWindow: Int = windowFrames / 2
    private var carrySamples = ShortArray(0)

    fun processInterleaved(
        input: ShortArray,
        inputSamplesCount: Int,
        speed: Float,
        volumeGain: Float,
    ): ShortArray {
        if (inputSamplesCount <= 0) return ShortArray(0)
        val clampedSpeed = speed.coerceIn(0.5f, 3.0f)
        if (abs(clampedSpeed - 1.0f) < 0.02f && carrySamples.isEmpty()) {
            if (abs(volumeGain - 1.0f) < 0.01f) {
                return if (inputSamplesCount == input.size) input else input.copyOf(inputSamplesCount)
            }
            val out = ShortArray(inputSamplesCount)
            for (i in 0 until inputSamplesCount) {
                out[i] = (input[i] * volumeGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return out
        }

        val combined = ShortArray(carrySamples.size + inputSamplesCount)
        if (carrySamples.isNotEmpty()) {
            System.arraycopy(carrySamples, 0, combined, 0, carrySamples.size)
        }
        System.arraycopy(input, 0, combined, carrySamples.size, inputSamplesCount)

        val totalFrames = combined.size / channels
        val minNeededFrames = windowFrames * 2
        if (totalFrames < minNeededFrames) {
            carrySamples = combined
            return ShortArray(0)
        }

        val outList = ShortArray(((totalFrames / clampedSpeed).toInt() + windowFrames * 2) * channels)
        var outSamples = 0
        var inFramePos = 0.0

        while (true) {
            val idx = inFramePos.toInt()
            if (idx + minNeededFrames > totalFrames) break

            if (clampedSpeed > 1.0f) {
                // Сжатие времени (ускорение): кроссфейд двух полуокон с перекрытием + пропуск
                val skipFrames = ((clampedSpeed - 1.0f) * halfWindow).toInt().coerceIn(1, windowFrames)
                val secondStart = (idx + skipFrames).coerceAtMost(totalFrames - halfWindow)
                if (outSamples + halfWindow * channels > outList.size) break
                for (f in 0 until halfWindow) {
                    val w2 = f.toFloat() / halfWindow.toFloat()
                    val w1 = 1.0f - w2
                    for (ch in 0 until channels) {
                        val s1 = combined[(idx + f) * channels + ch]
                        val s2 = combined[(secondStart + f) * channels + ch]
                        val mixed = ((s1 * w1 + s2 * w2) * volumeGain).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        outList[outSamples++] = mixed.toShort()
                    }
                }
                inFramePos += halfWindow + skipFrames
            } else {
                // Растяжение времени (замедление < 1.0x): копирование блока + кроссфейд повтора
                val repeatFrames = (((1.0f / clampedSpeed) - 1.0f) * halfWindow).toInt().coerceIn(1, halfWindow)
                if (outSamples + (halfWindow + repeatFrames) * channels > outList.size) break
                for (f in 0 until halfWindow) {
                    for (ch in 0 until channels) {
                        val v = (combined[(idx + f) * channels + ch] * volumeGain).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        outList[outSamples++] = v.toShort()
                    }
                }
                for (f in 0 until repeatFrames) {
                    val w2 = f.toFloat() / repeatFrames.toFloat()
                    val w1 = 1.0f - w2
                    for (ch in 0 until channels) {
                        val s1 = combined[(idx + halfWindow - repeatFrames + f) * channels + ch]
                        val s2 = combined[(idx + f) * channels + ch]
                        val mixed = ((s1 * w1 + s2 * w2) * volumeGain).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        outList[outSamples++] = mixed.toShort()
                    }
                }
                inFramePos += halfWindow
            }
        }

        val consumedSamples = (inFramePos.toInt().coerceAtMost(totalFrames)) * channels
        val remSamples = combined.size - consumedSamples
        carrySamples = if (remSamples > 0) {
            combined.copyOfRange(consumedSamples, combined.size)
        } else {
            ShortArray(0)
        }
        return outList.copyOf(outSamples)
    }

    fun reset() {
        carrySamples = ShortArray(0)
    }
}
