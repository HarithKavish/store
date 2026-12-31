package com.harithkavish.store.games

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NexusTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val nexus = FakeNexus()
    private val real = GameKey.box to Nexus.send

    @Before
    fun setUp() {
        GameKey.box = ReversingBox
        Nexus.send = nexus::answer
    }

    @After
    fun tearDown() {
        GameKey.box = real.first
        Nexus.send = real.second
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
        assertEquals(Standing.Known(Person("Asha", null)), Nexus.standing(app))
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
    fun `says who is signed in, and takes only a secure picture`() {
        assertEquals(Standing.Out, Nexus.standing(app))
        signIn()
        nexus.person = """{"name":"Asha","picture":"https://pictures.example/a.jpg"}"""
        assertEquals(Standing.Known(Person("Asha", "https://pictures.example/a.jpg")), Nexus.standing(app))
        nexus.person = """{"name":"Asha","picture":"http://pictures.example/a.jpg"}"""
        assertEquals(Standing.Known(Person("Asha", null)), Nexus.standing(app))
    }

    @Test
    fun `a no from Nexus is a refusal, and anything else is not`() {
        signIn()
        nexus.inTheWay = true
        assertEquals(Standing.Unreachable, Nexus.standing(app))
        nexus.inTheWay = false
        nexus.online = false
        assertEquals(Standing.Unreachable, Nexus.standing(app))
        nexus.online = true
        nexus.person = null
        assertEquals("a key that says nobody", Standing.Out, Nexus.standing(app))
        nexus.keys.clear()
        assertEquals(Standing.Out, Nexus.standing(app))
    }

    @Test
    fun `the games come from Nexus, or a reason why not`() = runBlocking {
        assertEquals(Games.Refused, GameArchive.fetch(app))
        signIn()
        assertEquals(listOf("Pop Game"), (GameArchive.fetch(app) as Games.Found).games.map { it.app.name })
        nexus.gamesDown = true
        assertEquals(Games.Unreachable, GameArchive.fetch(app))
        nexus.gamesDown = false
        nexus.keys.clear()
        assertEquals(Games.Refused, GameArchive.fetch(app))
    }

    @Test
    fun `who is signed in is kept, but counts for nothing without a key`() {
        nexus.signedIn()
        assertEquals("Asha", Account.read(app)!!.name)
        GameKey.forget(app)
        assertNull(Account.read(app))
    }
}
