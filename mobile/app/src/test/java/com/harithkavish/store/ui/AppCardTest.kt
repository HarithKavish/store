package com.harithkavish.store.ui

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import com.harithkavish.store.catalog.AndroidBuild
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.update.InstallState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AppCardTest {

    private fun app(slug: String, pkg: String = "com.example.$slug") = CatalogApp(
        slug = slug, name = slug, tagline = "What $slug does", category = "Tools", iconUrl = null,
        description = "All about $slug", androidBuild = AndroidBuild(pkg, null, null)
    )
    private val manifest = BuildManifest("1.1.0", "https://example.com/a.apk", 1000, null)
    private val row = AppRowState(app("music"), manifest, installedVersion = "1.0.0")

    private lateinit var list: RecyclerView
    private lateinit var adapter: AppAdapter

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_Store) }.setup().get()
        adapter = AppAdapter(IconLoader(CoroutineScope(Dispatchers.Unconfined)), SELF, {}, {})
        list = RecyclerView(activity)
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = adapter
        activity.setContentView(list, ViewGroup.LayoutParams(1080, 4000))
    }

    private fun show(vararg rows: AppRowState) {
        val done = java.util.concurrent.atomic.AtomicBoolean()
        adapter.submitList(rows.toList()) { done.set(true) }
        val deadline = System.currentTimeMillis() + 5000
        while (!done.get() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        assertTrue("list was not applied", done.get())
        shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS)
    }

    private fun holder(position: Int = 0) = list.findViewHolderForAdapterPosition(position) as AppAdapter.ViewHolder

    @Test
    fun `a climbing percentage changes the same card in place`() {
        show(row.copy(install = InstallState.Downloading(410, 1000)))
        val before = holder()
        val width = before.action.width
        assertEquals("41%", before.action.look?.text)

        show(row.copy(install = InstallState.Downloading(420, 1000)))
        assertSame("the card was swapped for another", before, holder())
        assertEquals("42%", before.action.look?.text)
        assertEquals(1, list.childCount)

        show(row.copy(install = InstallState.Installing))
        assertSame(before, holder())
        assertEquals("the button changed width", width, before.action.width)
    }

    @Test
    fun `an install state is a live change, another app is not`() {
        val installing = row.copy(install = InstallState.Queued)
        assertEquals(AppAdapter.LIVE, AppAdapter.Diff.getChangePayload(row, installing))
        assertNull(AppAdapter.Diff.getChangePayload(row, row.copy(app = row.app.copy(tagline = "New words"))))
    }

    @Test
    fun `a card opens and closes in place`() {
        show(row)
        val card = holder()
        val closed = card.itemView.height
        card.summary.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS)
        assertTrue(card.expander.isExpanded)
        assertTrue("open: ${card.itemView.height}, closed: $closed", card.itemView.height > closed)
        assertTrue("All about music" in textsIn(card.details))

        card.summary.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS)
        assertEquals(closed, card.itemView.height)
        assertEquals(View.GONE, card.expander.visibility)
    }

    @Test
    fun `Store's own card says nothing about Store, and has nothing to open`() {
        show(AppRowState(app("store", SELF), manifest, installedVersion = "1.1.0"))
        val card = holder()
        card.summary.performClick()
        assertFalse(textsIn(card.itemView).any { "What store does" in it || "All about store" in it })
        assertFalse(card.action.isEnabled)
    }

    private fun textsIn(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { textsIn(view.getChildAt(it)) }
        else -> emptyList()
    }

    private companion object {
        const val SELF = "com.harithkavish.store"
    }
}
