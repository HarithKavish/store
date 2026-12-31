package com.harithkavish.store.ui

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import com.harithkavish.store.games.FakeNexus
import com.harithkavish.store.games.GameKey
import com.harithkavish.store.games.Nexus
import com.harithkavish.store.games.ReversingBox
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The real screen, from a cold start. If this crashes, Store cannot even update itself. */
@RunWith(RobolectricTestRunner::class)
class StoreListActivityTest {

    private val real = GameKey.box to Nexus.send

    @Before
    fun setUp() {
        val nexus = FakeNexus()
        GameKey.box = ReversingBox
        Nexus.send = nexus::answer
        nexus.signedIn()
    }

    @After
    fun tearDown() {
        GameKey.box = real.first
        Nexus.send = real.second
    }

    private fun launchAndRecreate() {
        val controller = Robolectric.buildActivity(StoreListActivity::class.java).setup()
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS)
            Thread.sleep(LOAD_STEP_MS)
        }
        val list = controller.get().findViewById<RecyclerView>(R.id.appList)
        assertTrue("nothing on the page", list.childCount > 0)
        controller.recreate()
        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [34])
    fun `opens and survives being recreated on Android 14`() = launchAndRecreate()

    @Test
    @Config(sdk = [26])
    fun `opens and survives being recreated on Android 8`() = launchAndRecreate()

    @Test
    @Config(sdk = [34])
    fun `opens in every look, and a new one is worn at once`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (mode in Look.Mode.entries) for (finish in Look.Finish.entries) {
            Look.setMode(app, mode)
            Look.setFinish(app, finish)
            Robolectric.buildActivity(StoreListActivity::class.java).setup().pause().stop().destroy()
        }
        Look.setMode(app, Look.Mode.LIGHT)
        Look.setFinish(app, Look.Finish.SOLID)
        val controller = Robolectric.buildActivity(StoreListActivity::class.java).setup()
        val before = controller.get().lookColor(R.attr.storeText)
        val modes = controller.get().findViewById<SegmentedControl>(R.id.lookMode)
        modes.getChildAt(Look.Mode.DARK.ordinal).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals(Look.Mode.DARK, Look.mode(app))
        assertNotEquals("still the old look", before, controller.get().lookColor(R.attr.storeText))
    }

    /** The page itself never scrolls: only the panel's list does, and the panel has room on all four sides. */
    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
    fun `the apps scroll inside a panel with space all round`() {
        val activity = Robolectric.buildActivity(StoreListActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        val page = activity.findViewById<View>(R.id.page)
        val panel = activity.findViewById<View>(R.id.panel)
        val header = activity.findViewById<View>(R.id.header)
        assertTrue(panel.clipToOutline)
        assertTrue("left", panel.left > 0)
        assertTrue("right", panel.right < page.width)
        assertTrue("top", panel.top > header.bottom)
        assertTrue("bottom", panel.bottom < page.height)
        assertTrue("room for several apps: ${panel.height}", panel.height > page.height / 2)
        assertFalse(page.canScrollVertically(1))
    }

    private companion object {
        const val LOAD_STEP_MS = 30L
    }
}
