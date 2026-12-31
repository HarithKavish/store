package com.harithkavish.store.games

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub sends a download on to a storage server, which must never see the archive's key. */
class HttpTest {

    /** Answers every request with [answer], and keeps the headers it was sent. */
    private class Server(private val answer: () -> String) {
        val requests = CopyOnWriteArrayList<String>()
        val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val url get() = "http://127.0.0.1:${socket.localPort}/file"

        init {
            thread(isDaemon = true) {
                while (true) (runCatching { socket.accept() }.getOrNull() ?: break).use {
                    val lines = it.getInputStream().bufferedReader()
                    requests += generateSequence { lines.readLine()?.ifEmpty { null } }.joinToString("\n")
                    it.getOutputStream().run { write(answer().toByteArray()); flush() }
                }
            }
        }
    }

    private val servers = mutableListOf<Server>()
    private fun server(answer: () -> String) = Server(answer).also { servers += it }
    private fun to(url: String) = "HTTP/1.1 302 Found\r\nLocation: $url\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"

    @After
    fun tearDown() = servers.forEach { it.socket.close() }

    private val key = mapOf("Authorization" to "Bearer secret")

    @Test
    fun `the key stays with the server it is for`() {
        val storage = server { "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nhi" }
        val github = server { to(storage.url) }
        val body = Http.openWith(github.url, key).inputStream.bufferedReader().readText()
        assertEquals("hi", body)
        assertTrue("GitHub needs the key", "Bearer secret" in github.requests.single())
        assertFalse("the storage server was given the key", "secret" in storage.requests.single())
    }

    @Test
    fun `gives up on a redirect that never ends`() {
        lateinit var loop: Server
        loop = server { to(loop.url) }
        assertThrows(IOException::class.java) { Http.openWith(loop.url, key) }
    }
}
