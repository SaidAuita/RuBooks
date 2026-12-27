package android.util

import java.io.PrintWriter
import java.io.StringWriter
import java.util.Base64 as JvmBase64

object Log {
    @JvmStatic
    fun d(tag: String, msg: String): Int {
        return 0
    }

    @JvmStatic
    fun i(tag: String, msg: String): Int {
        println("I/$tag: $msg")
        return 0
    }

    @JvmStatic
    fun w(tag: String, msg: String): Int {
        println("W/$tag: $msg")
        return 0
    }

    @JvmStatic
    fun w(tag: String, msg: String, tr: Throwable?): Int {
        println("W/$tag: $msg${if (tr != null) " (${tr.message})" else ""}")
        return 0
    }

    @JvmStatic
    fun e(tag: String, msg: String): Int {
        System.err.println("E/$tag: $msg")
        return 0
    }

    @JvmStatic
    fun e(tag: String, msg: String, tr: Throwable?): Int {
        System.err.println("E/$tag: $msg")
        tr?.printStackTrace(System.err)
        return 0
    }

    @JvmStatic
    fun getStackTraceString(tr: Throwable?): String {
        if (tr == null) return ""
        val sw = StringWriter()
        tr.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String {
        var enc = if ((flags and URL_SAFE) != 0) JvmBase64.getUrlEncoder() else JvmBase64.getEncoder()
        if ((flags and NO_PADDING) != 0) enc = enc.withoutPadding()
        val s = enc.encodeToString(input)
        return if ((flags and NO_WRAP) != 0) s else s
    }

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray {
        val clean = str.trim()
        val dec = if ((flags and URL_SAFE) != 0 || clean.contains('-') || clean.contains('_')) {
            JvmBase64.getUrlDecoder()
        } else {
            JvmBase64.getMimeDecoder()
        }
        return dec.decode(clean)
    }
}
