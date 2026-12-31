package com.harithkavish.store.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.harithkavish.store.R
import com.harithkavish.store.games.FakeNexus
import com.harithkavish.store.games.GameArchive
import com.harithkavish.store.games.GameKey
import com.harithkavish.store.games.Nexus
import com.harithkavish.store.games.ReversingBox
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The Games tab, from signing in to a list of games. Nothing here reaches Nexus or GitHub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class GamesTabTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val realBox = GameKey.box
    private val realReader = GameArchive.reader
    private val realSend = Nexus.send
    private val nexus = FakeNexus()

    @Before
    fun setUp() {
        GameKey.box = ReversingBox
        Nexus.send = nexus::answer
        Nexus.dropToken()
        GameArchive.reader = { url, token -> if (token.startsWith("ghs_")) answer(url) else error("not a GitHub token") }
    }

    @After
    fun tearDown() {
        GameKey.box = realBox
        GameArchive.reader = realReader
        Nexus.send = realSend
        Nexus.dropToken()
    }

    private fun answer(url: String) = if ("catalog.json" in url) {
        """{"games":[{"slug":"pop","name":"Pop Game","package_name":"com.example.pop"}]}"""
    } else {
        """[{"tag_name":"pop-v1.0-1","assets":[{"name":"p.apk","state":"uploaded","size":5,"url":"${GameArchive.API}releases/assets/1"}]}]"""
    }

    private fun controller(intent: Intent? = null) = Robolectric.buildActivity(StoreListActivity::class.java, intent).setup()
    private fun StoreListActivity.goTo(section: Section) =
        findViewById<SegmentedControl>(R.id.sections).getChildAt(section.ordinal).performClick()
    private fun open(): StoreListActivity = controller().get().apply { goTo(Section.GAMES) }

    private fun keepKey() {
        nexus.keys += "nx_kept"
        GameKey.keep(app, "nx_kept")
    }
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
        findViewById<RecyclerView>(R.id.appList).findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT)
        return found.any { it.isShown }
    }

    @Test
    fun `signs in through the browser and shows the games`() {
        val controller = controller()
        val screen = controller.get().apply { goTo(Section.GAMES) }
        screen.settle { screen.findViewById<View>(R.id.connectSignIn) != null }
        assertFalse(screen.shows("Pop Game"))

        screen.findViewById<View>(R.id.connectSignIn).performClick()
        val page = shadowOf(app).nextStartedActivity.data!!
        assertEquals("connect.harithkavish.com", page.host)
        screen.goTo(Section.APPS)

        controller.newIntent(back(nexus.link("code=one-time&state=another")))
        assertNull("took an answer to another question", GameKey.read(app))

        controller.newIntent(back(nexus.allow(page)))
        screen.settle { screen.shows("Pop Game") }
        assertTrue("no games on the page", screen.shows("Pop Game"))
        assertEquals("nx_0", GameKey.read(app))
    }

    /** Android may end Store while the browser is in front. The link then starts it afresh. */
    @Test
    fun `finishes a sign-in it was ended in the middle of`() {
        val screen = controller(back(nexus.allow(Nexus.begin(app)))).get()
        screen.settle { screen.shows("Pop Game") }
        assertTrue(screen.shows("Pop Game"))
    }

    @Test
    fun `says why it could not sign in`() {
        val link = nexus.allow(Nexus.begin(app))
        nexus.online = false
        val screen = controller(back(link)).get()
        screen.settle { screen.shows(app.getString(R.string.connect_offline)) }
        assertTrue(screen.shows(app.getString(R.string.connect_offline)))
        assertTrue("no way to try again", screen.findViewById<View>(R.id.connectSignIn).isEnabled)
    }

    @Test
    fun `stopped in Nexus, it says so and offers to sign in again`() {
        GameKey.keep(app, "nx_removed")
        val screen = open()
        screen.settle { screen.shows(app.getString(R.string.connect_refused)) }
        assertTrue(screen.shows(app.getString(R.string.connect_refused)))
    }

    @Test
    fun `signing out gives the access back`() {
        keepKey()
        val screen = open()
        screen.settle { screen.findViewById<View>(R.id.disconnect) != null }
        screen.findViewById<View>(R.id.disconnect).performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        screen.settle { nexus.keys.isEmpty() && screen.findViewById<View>(R.id.connectSignIn) != null }
        assertTrue("Nexus was not told", nexus.keys.isEmpty())
        assertNull(GameKey.read(app))
        assertNotNull(screen.findViewById<View>(R.id.connectSignIn))
    }

    @Test
    fun `a kept key goes straight to the games, and apps stay on their own side`() {
        keepKey()
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertTrue(screen.shows("Pop Game"))
        assertNotNull(screen.findViewById<TextView>(R.id.disconnect))
        screen.findViewById<SegmentedControl>(R.id.sections).getChildAt(Section.APPS.ordinal).performClick()
        screen.settle { !screen.shows("Pop Game") }
        assertFalse(screen.shows("Pop Game"))
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land-xhdpi")
    fun `is there sideways too`() {
        keepKey()
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertTrue(screen.shows("Pop Game"))
    }
}
