package com.harithkavish.store.games

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GameKeyTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val real = GameKey.box
    private val key = "github_pat_" + "a1B2_".repeat(8)

    @After
    fun tearDown() {
        GameKey.box = real
    }

    @Test
    fun `finds the key in what was copied, and takes no other kind`() {
        assertEquals(key, GameKey.find(" $key\n"))
        assertNull(GameKey.find("ghp_" + "a".repeat(36)))
        assertNull(GameKey.find("github_pat_short"))
        assertNull(GameKey.find(null))
    }

    @Test
    fun `is kept sealed, read back, and forgotten`() {
        GameKey.box = ReversingBox
        GameKey.keep(context, key)
        val stored = context.getSharedPreferences("game_archive", Context.MODE_PRIVATE).all.values
        assertFalse("stored as it is", stored.any { key in it.toString() })
        assertEquals(key, GameKey.read(context))
        GameKey.forget(context)
        assertNull(GameKey.read(context))
    }

    @Test
    fun `a key the phone can no longer unseal counts as none`() {
        GameKey.box = ReversingBox
        GameKey.keep(context, key)
        GameKey.box = object : GameKey.Box {
            override fun seal(text: String) = text
            override fun unseal(sealed: String): String = error("lost")
        }
        assertNull(GameKey.read(context))
    }
}

/** Stands in for the phone's keystore. */
object ReversingBox : GameKey.Box {
    override fun seal(text: String) = text.reversed()
    override fun unseal(sealed: String) = sealed.reversed()
}
