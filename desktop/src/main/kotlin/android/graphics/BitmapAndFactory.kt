package android.graphics

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.io.OutputStream

class Bitmap internal constructor(
    internal val skiaImage: Image,
) {
    val width: Int get() = skiaImage.width
    val height: Int get() = skiaImage.height

    enum class CompressFormat {
        JPEG,
        PNG,
        WEBP,
        WEBP_LOSSY,
        WEBP_LOSSLESS,
    }

    fun compress(format: CompressFormat, quality: Int, stream: OutputStream): Boolean {
        return runCatching {
            val skiaFmt = when (format) {
                CompressFormat.JPEG -> EncodedImageFormat.JPEG
                CompressFormat.PNG -> EncodedImageFormat.PNG
                CompressFormat.WEBP,
                CompressFormat.WEBP_LOSSY,
                CompressFormat.WEBP_LOSSLESS,
                -> EncodedImageFormat.WEBP
            }
            val data = skiaImage.encodeToData(skiaFmt, quality.coerceIn(1, 100)) ?: return false
            stream.write(data.bytes)
            true
        }.getOrDefault(false)
    }

    fun recycle() {
        runCatching { skiaImage.close() }
    }

    companion object {
        @JvmStatic
        fun createScaledBitmap(src: Bitmap, dstWidth: Int, dstHeight: Int, filter: Boolean): Bitmap {
            val w = dstWidth.coerceAtLeast(1)
            val h = dstHeight.coerceAtLeast(1)
            val info = ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            val surface = Surface.makeRaster(info)
            try {
                val sampling = if (filter) SamplingMode.LINEAR else SamplingMode.DEFAULT
                surface.canvas.drawImageRect(
                    src.skiaImage,
                    org.jetbrains.skia.Rect.makeWH(src.width.toFloat(), src.height.toFloat()),
                    org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()),
                    sampling,
                    null,
                    true,
                )
                return Bitmap(surface.makeImageSnapshot())
            } finally {
                runCatching { surface.close() }
            }
        }
    }
}

object BitmapFactory {
    class Options {
        var inJustDecodeBounds: Boolean = false
        var inSampleSize: Int = 1
        var outWidth: Int = -1
        var outHeight: Int = -1
    }

    @JvmStatic
    fun decodeByteArray(data: ByteArray, offset: Int, length: Int, opts: Options? = null): Bitmap? {
        if (length <= 0 || offset < 0 || offset + length > data.size) return null
        val slice = if (offset == 0 && length == data.size) data else data.copyOfRange(offset, offset + length)
        return runCatching {
            val img = Image.makeFromEncoded(slice)
            opts?.outWidth = img.width
            opts?.outHeight = img.height
            if (opts?.inJustDecodeBounds == true) {
                img.close()
                return null
            }
            val sample = (opts?.inSampleSize ?: 1).coerceAtLeast(1)
            if (sample > 1) {
                val base = Bitmap(img)
                val scaled = Bitmap.createScaledBitmap(
                    base,
                    (img.width / sample).coerceAtLeast(1),
                    (img.height / sample).coerceAtLeast(1),
                    true,
                )
                base.recycle()
                scaled
            } else {
                Bitmap(img)
            }
        }.getOrNull()
    }

    @JvmStatic
    fun decodeFile(pathName: String, opts: Options? = null): Bitmap? {
        val f = File(pathName)
        if (!f.exists() || !f.isFile || f.length() <= 0L) return null
        val bytes = runCatching { f.readBytes() }.getOrNull() ?: return null
        return decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
