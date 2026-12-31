package com.harithkavish.store.games

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NexusTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val nexus = FakeNexus()
    private val real = Triple(GameKey.box, Nexus.send, GameArchive.reader)

    @Before
    fun setUp() {
        GameKey.box = ReversingBox
        Nexus.send = nexus::answer
        Nexus.dropToken()
    }

    @After
    fun tearDown() {
        GameKey.box = real.first
        Nexus.send = real.second
        GameArchive.reader = real.third
        Nexus.dropToken()
    }

    private fun signIn() = nexus.allow(Nexus.begin(app)).let { Nexus.finish(app, it) }

    @Test
    fun `asks the way Nexus reads it, and keeps its secret to itself`() {
        val page = Nexus.begin(app)
        assertEquals("https://connect.harithkavish.com/apps/connect", page.toString().substringBefore('?'))
        assertEquals("store", page.getQueryParameter("app"))
        // The shapes service/src/apps.js insists on.
        assertTrue(Regex("[\\w-]{43}").matches(page.getQueryParameter("challenge")!!))
        assertTrue(Regex("[\\w-]{16,128}").matches(page.getQueryParameter("state")!!))
        val verifier = GameKey.read(app, GameKey.PENDING)!!.substringAfter(' ')
        assertEquals(43, verifier.length)
        assertFalse(verifier in page.toString())
    }

    @Test
    fun `a sign-in ends with a key, once`() {
        val link = nexus.allow(Nexus.begin(app))
        assertTrue(Nexus.answers(app, link))
        assertEquals(Nexus.SignIn.DONE, Nexus.finish(app, link))
        assertEquals("nx_0", GameKey.read(app))
        assertFalse("the same link again", Nexus.answers(app, link))
        assertEquals("ghs_1", Nexus.token(app))
    }

    @Test
    fun `a link nobody here asked for is left alone`() {
        val stray = nexus.link("code=x")
        assertFalse(Nexus.answers(app, stray))
        val link = nexus.allow(Nexus.begin(app))
        assertFalse(Nexus.answers(app, stray))
        assertFalse(Nexus.answers(app, nexus.link("code=x&state=other")))
        assertFalse(Nexus.answers(app, Uri.parse(app.packageName + ":connected")))
        assertFalse(Nexus.answers(app, Uri.parse(link.toString().replace("connected", "elsewhere"))))
        assertTrue("and does not spoil the real one", Nexus.answers(app, link))
    }

    @Test
    fun `says whether it was refused, unreachable, or could not be kept`() {
        Nexus.begin(app)
        assertEquals(Nexus.SignIn.EXPIRED, Nexus.finish(app, nexus.link("code=wrong")))

        val link = nexus.allow(Nexus.begin(app))
        nexus.online = false
        assertEquals(Nexus.SignIn.OFFLINE, Nexus.finish(app, link))
        nexus.online = true

        val other = nexus.allow(Nexus.begin(app))
        GameKey.box = object : GameKey.Box {
            override fun seal(text: String): String = error("no keystore")
            override fun unseal(sealed: String) = ReversingBox.unseal(sealed)
        }
        assertEquals(Nexus.SignIn.NOT_KEPT, Nexus.finish(app, other))
        assertTrue("a key nobody holds stayed allowed", nexus.keys.isEmpty())
        assertNull(GameKey.read(app))
    }

    @Test
    fun `signing in again gives up the access it replaces`() {
        signIn()
        nexus.keys += "nx_other-phone"
        signIn()
        assertEquals(setOf("nx_other-phone", GameKey.read(app)), nexus.keys)
    }

    @Test
    fun `one GitHub token serves until it is nearly over`() {
        signIn()
        assertEquals("ghs_1", Nexus.token(app))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(49))
        assertEquals("ghs_1", Nexus.token(app))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        assertEquals("ghs_2", Nexus.token(app))
        signIn()
        assertEquals("a new sign-in used the old one's token", "ghs_3", Nexus.token(app))
        assertTrue(SystemClock.elapsedRealtime() > 0)
    }

    @Test
    fun `a no from Nexus is a refusal, and anything else is not`() {
        signIn()
        nexus.inTheWay = true
        assertFalse(assertThrows(IOException::class.java) { Nexus.token(app) } is RefusedException)
        nexus.inTheWay = false
        nexus.keys.clear()
        assertThrows(RefusedException::class.java) { Nexus.token(app) }
    }

    @Test
    fun `the archive gets a new token when GitHub turns one down, and gives up after that`() = runBlocking {
        assertEquals(Games.NoKey, GameArchive.fetch(app))
        signIn()
        val tried = mutableListOf<String>()
        GameArchive.reader = { url, token ->
            tried += token
            if (token == "ghs_1") throw RefusedException()
            if ("catalog.json" in url) """{"games":[]}""" else "[]"
        }
        assertEquals(Games.Found(emptyList()), GameArchive.fetch(app))
        assertEquals(listOf("ghs_1", "ghs_2", "ghs_2"), tried)

        GameArchive.reader = { _, _ -> throw RefusedException() }
        assertEquals(Games.Refused, GameArchive.fetch(app))
        assertEquals("asked for more than one more", 3, nexus.tokens)
        nexus.online = false
        assertEquals(Games.Unreachable, GameArchive.fetch(app))
    }
}
