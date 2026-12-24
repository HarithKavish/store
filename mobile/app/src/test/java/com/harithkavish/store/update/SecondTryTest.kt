package com.harithkavish.store.update

import android.app.Application
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A silent update that Play Protect refuses the first time, from the tap to the end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecondTryTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var server: ServerSocket
    @Volatile private var downloads = 0

    @Before
    fun setUp() {
        server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            // Ends when the test closes the server.
            while (true) (runCatching { server.accept() }.getOrNull() ?: break).use {
                val request = it.getInputStream().bufferedReader()
                while (!request.readLine().isNullOrEmpty()) Unit
                downloads++
                val body = ByteArray(50_000)
                it.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(body)
                    flush()
                }
            }
        }
        Installs.silentGapMs = GAP
    }

    @After
    fun tearDown() {
        server.close()
        Installs.silentGapMs = InstallPlan.SILENT_GAP_MS
    }

    private fun state(slug: String) = Installs.states.value[slug]

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("waited too long for: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(5)
        }
    }

    /** Store updating itself, which Android allows without asking, up to its first commit. */
    private fun startAndRefuse(slug: String) {
        val request = InstallRequest(slug, slug, context.packageName, "9.9.9", "http://127.0.0.1:${server.localPort}/app.apk", 50_000)
        assertTrue(ApkInstaller(context).installsSilently(context.packageName))
        Installs.start(context, listOf(request))
        waitUntil("the first commit") { state(slug) == InstallState.Installing }
        finish(slug, PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed for file:///x")
    }

    private fun finish(slug: String, status: Int, message: String?) {
        val session = context.packageManager.packageInstaller.mySessions.maxOf { it.sessionId }
        Installs.onFinished(slug, session, SessionResult.from(status, message))
    }

    @Test
    fun `goes through by itself, with nothing to confirm`() {
        val began = System.currentTimeMillis()
        startAndRefuse("again")
        waitUntil("the second try") { state("again") == InstallState.Finishing }
        waitUntil("the second commit") { state("again") == InstallState.Installing }
        assertTrue("committed inside Android's limit", System.currentTimeMillis() - began >= GAP)
        assertEquals(2, downloads)
        assertTrue(Installs.confirmations.value.isEmpty())
        finish("again", PackageInstaller.STATUS_SUCCESS, null)
        waitUntil("the end") { state("again") == null }
    }

    @Test
    fun `tries no more than twice`() {
        startAndRefuse("twice")
        waitUntil("the second commit") { downloads == 2 && state("twice") == InstallState.Installing }
        finish("twice", PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed")
        waitUntil("the end") { state("twice") == null }
        Thread.sleep(GAP)
        assertEquals(2, downloads)
    }

    @Test
    fun `can be stopped before the second try`() {
        startAndRefuse("stopped")
        waitUntil("the second try") { state("stopped") == InstallState.Finishing }
        Installs.stop("stopped")
        var committed = false
        waitUntil("the end") {
            committed = committed || state("stopped") == InstallState.Installing
            state("stopped") == null
        }
        assertFalse(committed)
    }

    private companion object {
        const val GAP = 1_200L
    }
}
