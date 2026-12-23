package com.harithkavish.store.ui

import android.os.Looper
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The real screen, from a cold start. If this crashes, Store cannot even update itself. */
@RunWith(RobolectricTestRunner::class)
class StoreListActivityTest {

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

    private companion object {
        const val LOAD_STEP_MS = 30L
    }
}
