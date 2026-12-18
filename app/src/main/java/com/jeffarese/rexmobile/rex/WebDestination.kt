package com.jeffarese.rexmobile.rex

import java.net.URI
import java.net.URISyntaxException

/** A browser destination, never a local Android file or an arbitrary intent URI. */
internal class WebDestination private constructor(val uri: URI) {
    val url: String get() = uri.toString()

    companion object {
        fun parse(url: String): WebDestination? {
            if (url.length > 8192 || url.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
            val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
            if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return null
            if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0) return null
            return WebDestination(uri)
        }
    }
}
