package com.harithkavish.store.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.harithkavish.store.R
import com.harithkavish.store.games.GameArchive
import com.harithkavish.store.games.GameKey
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

/** The Games tab, from no key to a list of games. Nothing here reaches GitHub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class GamesTabTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val realBox = GameKey.box
    private val realReader = GameArchive.reader
    private val key = "github_pat_" + "a".repeat(30)

    @Before
    fun setUp() {
        GameKey.box = ReversingBox
        GameKey.forget(app)
        GameArchive.reader = { url, used -> if (used == key) answer(url) else error("another key") }
    }

    @After
    fun tearDown() {
        GameKey.box = realBox
        GameArchive.reader = realReader
    }

    private fun answer(url: String) = if ("catalog.json" in url) {
        """{"games":[{"slug":"pop","name":"Pop Game","package_name":"com.example.pop"}]}"""
    } else {
        """[{"tag_name":"pop-v1.0-1","assets":[{"name":"p.apk","state":"uploaded","size":5,"url":"${GameArchive.API}releases/assets/1"}]}]"""
    }

    private fun open(): StoreListActivity {
        val activity = Robolectric.buildActivity(StoreListActivity::class.java).setup().get()
        activity.findViewById<SegmentedControl>(R.id.sections).getChildAt(Section.GAMES.ordinal).performClick()
        return activity
    }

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

    private fun copy(text: String) =
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))

    @Test
    fun `asks for the key, takes it from the clipboard, and shows the games`() {
        val screen = open()
        screen.settle { screen.findViewById<View>(R.id.connectPaste) != null }
        assertFalse(screen.shows("Pop Game"))

        copy("not a key")
        screen.findViewById<View>(R.id.connectPaste).performClick()
        screen.settle { screen.shows(app.getString(R.string.connect_nothing_copied)) }
        assertTrue("says nothing was copied", screen.shows(app.getString(R.string.connect_nothing_copied)))
        assertNull(GameKey.read(app))

        copy(key)
        screen.findViewById<View>(R.id.connectPaste).performClick()
        screen.settle { screen.shows("Pop Game") }
        assertTrue("no games on the page", screen.shows("Pop Game"))
        assertEquals(key, GameKey.read(app))
        assertFalse("the key was left on the clipboard", app.getSystemService(ClipboardManager::class.java).hasPrimaryClip())
    }

    @Test
    fun `a kept key goes straight to the games, and apps stay on their own side`() {
        GameKey.keep(app, key)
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
        GameKey.keep(app, key)
        val screen = open()
        screen.settle { screen.shows("Pop Game") }
        assertTrue(screen.shows("Pop Game"))
    }
}
