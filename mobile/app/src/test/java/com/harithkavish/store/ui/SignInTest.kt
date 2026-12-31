package com.harithkavish.store.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.harithkavish.store.R
import com.harithkavish.store.games.FakeNexus
import com.harithkavish.store.games.Account
import com.harithkavish.store.games.GameKey
import com.harithkavish.store.games.Nexus
import com.harithkavish.store.games.ReversingBox
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Signing in and out, and what Store shows on either side of it. Nothing here reaches Nexus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class SignInTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val realBox = GameKey.box
    private val realSend = Nexus.send
    private val nexus = FakeNexus()

    @Before
    fun setUp() {
        GameKey.box = ReversingBox
        Nexus.send = nexus::answer
    }

    @After
    fun tearDown() {
        GameKey.box = realBox
        Nexus.send = realSend
    }

    private fun controller(intent: Intent? = null) = Robolectric.buildActivity(StoreListActivity::class.java, intent).setup()
    private fun StoreListActivity.goTo(section: Section) =
        findViewById<SegmentedControl>(R.id.sections).getChildAt(section.ordinal).performClick()
    private fun open(): StoreListActivity = controller().get().apply { goTo(Section.GAMES) }

    private fun back(link: Uri) = Intent(Intent.ACTION_VIEW, link)

    private fun StoreListActivity.settle(until: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS)
            if (until()) return
            Thread.sleep(10)
        }
    }

    private fun StoreListActivity.shows(words: String): Boolean {
        val found = ArrayList<View>()
        findViewById<View>(R.id.page).findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT)
        return found.any { it.isShown }
    }
    private fun StoreListActivity.shows(words: Int) = shows(getString(words))

    private val everything = listOf(R.id.panel, R.id.sections, R.id.search, R.id.filters)

    /** Nothing but the title row and the way to sign in, with no app or game behind it either. */
    private fun assertShut(screen: StoreListActivity) {
        assertTrue(screen.shows("Sign into Nexus for Nexus Android App Store"))
        everything.forEach { assertFalse(screen.resources.getResourceName(it), screen.findViewById<View>(it).isShown) }
        assertEquals(0, screen.findViewById<RecyclerView>(R.id.appList).adapter!!.itemCount)
        assertTrue("no way in", screen.findViewById<View>(R.id.gateSignIn).isEnabled)
        assertTrue("the look can still be changed", screen.findViewById<View>(R.id.lookButton).isShown)
        assertEquals("", screen.findViewById<AvatarView>(R.id.profile).initial)
    }

    private fun assertOpen(screen: StoreListActivity) {
        assertFalse(screen.shows(R.string.gate_title))
        everything.forEach { assertTrue(screen.resources.getResourceName(it), screen.findViewById<View>(it).isShown) }
        assertEquals("A", screen.findViewById<AvatarView>(R.id.profile).initial)
    }

    /** What tapping the picture in the corner offers, and tapping [pick] in it. */
    private fun StoreListActivity.account(pick: Int? = null): List<String> {
        findViewById<View>(R.id.profile).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val list = shadowOf(app).latestPopupWindow!!.contentView.let { root ->
            generateSequence(listOf(root)) { level -> level.flatMap { (it as? ViewGroup)?.children?.toList().orEmpty() }.ifEmpty { null } }
                .flatten().filterIsInstance<ListView>().first()
        }
        val items = (0 until list.adapter.count).map { list.adapter.getItem(it) as MenuItem }
        pick?.let { words -> list.performItemClick(null, items.indexOfFirst { it.title == getString(words) }, 0) }
        return items.map { it.title.toString() }
    }

    @Test
    fun `with nobody signed in there is no app and no game, only the way in`() {
        val screen = controller().get()
        assertShut(screen)
        screen.settle { false }
        assertShut(screen)
        assertTrue("asked without a key: ${nexus.asked}", nexus.asked.isEmpty())
        assertEquals(listOf(app.getString(R.string.sign_in)), screen.account())
    }

    @Test
    fun `signs in through the browser, from the button or the corner`() {
        val controller = controller()
        val screen = controller.get()
        screen.findViewById<View>(R.id.gateSignIn).performClick()
        assertEquals("connect.harithkavish.com", shadowOf(app).nextStartedActivity.data!!.host)
        screen.account(pick = R.string.sign_in)
        val page = shadowOf(app).nextStartedActivity.data!!

        controller.newIntent(back(nexus.link("code=one-time&state=another")))
        assertNull("took an answer to another question", GameKey.read(app))
        assertShut(screen)

        controller.newIntent(back(nexus.allow(page)))
        screen.goTo(Section.GAMES)
        screen.settle { screen.shows("Pop Game") }
        assertOpen(screen)
        assertTrue("no games on the page", screen.shows("Pop Game"))
        assertEquals("nx_0", GameKey.read(app))
    }

    /** Android may end Store while the browser is in front. The link then starts it afresh. */
    @Test
    fun `finishes a sign-in it was ended in the middle of`() {
        val screen = controller(back(nexus.allow(Nexus.begin(app)))).get()
        screen.settle { screen.findViewById<View>(R.id.panel).isShown }
        assertOpen(screen)
    }

    @Test
    fun `says why it could not sign in`() {
        val link = nexus.allow(Nexus.begin(app))
        nexus.online = false
        val screen = controller(back(link)).get()
        screen.settle { screen.shows(R.string.connect_offline) }
        assertTrue(screen.shows(R.string.connect_offline))
        assertShut(screen)
    }

    @Test
    fun `stopped in Nexus, everything goes and it asks to sign in again`() {
        nexus.signedIn()
        nexus.keys.clear()
        val screen = open()
        screen.settle { screen.shows(R.string.connect_refused) }
        assertTrue(screen.shows(R.string.connect_refused))
        assertShut(screen)
        assertNull("still counts as signed in next time", Account.read(app))
    }

    /** Store 0.0.6 kept a key that reads games only. */
    @Test
    fun `a key from before does not open it`() {
        nexus.signedIn()
        Account.forget(app)
        nexus.person = null
        val screen = controller().get()
        screen.settle { screen.shows(R.string.connect_refused) }
        assertShut(screen)
    }

    @Test
    fun `signing out takes everything off the page and tells Nexus`() {
        nexus.signedIn()
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertEquals(listOf("Asha", app.getString(R.string.sign_out)), screen.account(pick = R.string.sign_out))
        assertFalse("still on show", screen.findViewById<View>(R.id.panel).isShown)
        screen.settle { nexus.keys.isEmpty() && screen.findViewById<RecyclerView>(R.id.appList).adapter!!.itemCount == 0 }
        assertTrue("Nexus was not told", nexus.keys.isEmpty())
        assertNull(GameKey.read(app))
        assertShut(screen)
    }

    @Test
    fun `stays signed in without a network, and when only the games are down`() {
        nexus.signedIn()
        nexus.gamesDown = true
        val screen = open()
        screen.settle { screen.shows(R.string.games_load_failed) }
        assertTrue(screen.shows(R.string.games_load_failed))
        assertOpen(screen)
        nexus.online = false
        val again = open()
        again.settle { again.shows(R.string.games_load_failed) }
        assertOpen(again)
    }

    @Test
    fun `apps and games stay on their own sides`() {
        nexus.signedIn()
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertTrue(screen.shows("Pop Game"))
        screen.goTo(Section.APPS)
        screen.settle { !screen.shows("Pop Game") }
        assertFalse(screen.shows("Pop Game"))
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land-xhdpi")
    fun `is the same sideways`() {
        assertShut(controller().get())
        nexus.signedIn()
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertOpen(screen)
        assertTrue(screen.shows("Pop Game"))
    }
}
