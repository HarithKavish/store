package com.harithkavish.store.games

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Opens any address Store reads files from, with this phone's key where that is needed. */
object Http {

    private const val MAX_HOPS = 5

    fun open(context: Context, url: String, prepare: HttpURLConnection.() -> Unit = {}): HttpURLConnection =
        if (GameArchive.owns(url)) openWith(url, key(context), prepare)
        else (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            prepare()
        }

    private fun key(context: Context) =
        mapOf("Authorization" to "Bearer ${GameKey.read(context) ?: throw IOException("nobody is signed in")}")

    /**
     * Sends [headers], the key among them, only to the server [url] names. Nexus answers a
     * request for an APK with a redirect to a storage server, which must not be given the key
     * (and refuses a request that has one), so redirects are followed here by hand.
     */
    internal fun openWith(url: String, headers: Map<String, String>, prepare: HttpURLConnection.() -> Unit = {}): HttpURLConnection {
        val start = URL(url)
        var at = start
        repeat(MAX_HOPS) {
            val connection = (at.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                prepare()
                if (at.protocol == start.protocol && at.host == start.host && at.port == start.port) {
                    headers.forEach(::setRequestProperty)
                }
            }
            val code = try {
                connection.responseCode
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
            val next = if (code in REDIRECTS) connection.getHeaderField("Location") else null
            if (next == null) return connection
            connection.disconnect()
            at = URL(at, next)
            if (start.protocol == "https" && at.protocol != "https") throw IOException("redirected to an insecure address")
        }
        throw IOException("redirected too many times")
    }

    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
}
