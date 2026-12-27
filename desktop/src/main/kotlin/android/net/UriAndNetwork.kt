package android.net

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

class Uri private constructor(
    private val raw: String,
    private val backingFile: File? = null,
) {
    val scheme: String?
        get() {
            if (backingFile != null) return "file"
            val idx = raw.indexOf("://")
            if (idx > 0) return raw.substring(0, idx)
            val colon = raw.indexOf(':')
            if (colon > 1) return raw.substring(0, colon) // ignore Windows drive letters like C:\
            return null
        }

    val path: String?
        get() = backingFile?.absolutePath ?: run {
            val withoutQuery = raw.substringBefore('?').substringBefore('#')
            val idx = withoutQuery.indexOf("://")
            if (idx >= 0) {
                val afterAuth = withoutQuery.substring(idx + 3)
                if (scheme == "file") {
                    runCatching { File(java.net.URI(raw)).absolutePath }.getOrElse {
                        afterAuth.removePrefix("/")
                    }
                } else {
                    val slash = afterAuth.indexOf('/')
                    if (slash >= 0) afterAuth.substring(slash) else ""
                }
            } else {
                withoutQuery
            }
        }

    val lastPathSegment: String?
        get() {
            if (backingFile != null) return backingFile.name
            val p = path ?: return null
            return p.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { null }
        }

    fun getQueryParameter(key: String): String? {
        val qIdx = raw.indexOf('?')
        if (qIdx < 0 || qIdx == raw.lastIndex) return null
        val query = raw.substring(qIdx + 1).substringBefore('#')
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            if (URLDecoder.decode(k, "UTF-8") == key) {
                val v = if (eq >= 0) pair.substring(eq + 1) else ""
                return URLDecoder.decode(v, "UTF-8")
            }
        }
        return null
    }

    fun toFileOrNull(): File? {
        if (backingFile != null) return backingFile
        if (raw.startsWith("file:/", ignoreCase = true)) {
            return runCatching { File(java.net.URI(raw)) }.getOrNull()
        }
        val candidate = File(raw)
        return if (candidate.isAbsolute || raw.startsWith("\\\\")) candidate else null
    }

    override fun toString(): String = backingFile?.toURI()?.toString() ?: raw
    override fun equals(other: Any?): Boolean = other is Uri && toString() == other.toString()
    override fun hashCode(): Int = toString().hashCode()

    class Builder {
        private var schemeVal: String = ""
        private var authorityVal: String = ""
        private var pathVal: String = ""
        private val params = mutableListOf<Pair<String, String>>()

        fun scheme(s: String): Builder = apply { schemeVal = s }
        fun authority(a: String): Builder = apply { authorityVal = a }
        fun path(p: String): Builder = apply { pathVal = p }
        fun appendPath(segment: String): Builder = apply {
            pathVal = if (pathVal.endsWith("/")) "$pathVal$segment" else "$pathVal/$segment"
        }
        fun appendQueryParameter(key: String, value: String): Builder = apply {
            params += key to value
        }
        fun build(): Uri {
            val q = if (params.isEmpty()) {
                ""
            } else {
                "?" + params.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }
            }
            val prefix = if (schemeVal.isNotEmpty()) "$schemeVal://$authorityVal" else authorityVal
            return parse("$prefix$pathVal$q")
        }
    }

    companion object {
        @JvmStatic
        fun parse(uriString: String): Uri {
            val trimmed = uriString.trim()
            if (trimmed.startsWith("file:/", ignoreCase = true)) {
                val f = runCatching { File(java.net.URI(trimmed)) }.getOrNull()
                if (f != null) return Uri(trimmed, f)
            }
            return Uri(trimmed, null)
        }

        @JvmStatic
        fun fromFile(file: File): Uri = Uri(file.toURI().toString(), file)
    }
}

class Network

class NetworkCapabilities {
    fun hasTransport(transportType: Int): Boolean =
        transportType == TRANSPORT_WIFI || transportType == TRANSPORT_ETHERNET

    companion object {
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
        const val TRANSPORT_ETHERNET = 3
    }
}

class ConnectivityManager {
    open class NetworkCallback {
        open fun onAvailable(network: Network) {}
        open fun onLost(network: Network) {}
        open fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {}
    }

    val activeNetwork: Network = Network()
    val isActiveNetworkMetered: Boolean get() = false

    fun getNetworkCapabilities(network: Network?): NetworkCapabilities = NetworkCapabilities()

    fun registerDefaultNetworkCallback(callback: NetworkCallback) {}
    fun unregisterNetworkCallback(callback: NetworkCallback) {}
}
