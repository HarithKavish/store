package com.harithkavish.store.games

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The list of games, in the shape service/src/games.js of HarithKavish/nexus gives it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GameArchiveTest {

    private fun parse(games: String) = GameArchive.parse(JSONObject("""{"games":$games}"""))

    private fun pop(icon: String = "/v1/games/pop/icon", file: String = "/v1/games/pop/apk/160") = parse(
        """[{"slug":"pop","name":"Pop","tagline":"T","category":"Puzzle","accent":"#ff0000","description":"D",
             "package_name":"com.example.pop","requirements":"Android 5","icon":"$icon",
             "build":{"version":"1.5.3.20","version_code":160,"size":7,"notes":" Notes \n","file":"$file"}}]"""
    ).single()

    @Test
    fun `reads a game and its newest version`() {
        val game = pop()
        assertEquals("game:pop", game.app.slug)
        assertEquals("com.example.pop", game.app.androidBuild!!.packageName)
        assertEquals("Android 5", game.app.androidBuild!!.requirements)
        assertEquals("https://connect.harithkavish.com/v1/games/pop/icon", game.app.iconUrl)
        assertEquals("1.5.3.20", game.build!!.version)
        assertEquals(160L, game.build!!.versionCode)
        assertEquals("https://connect.harithkavish.com/v1/games/pop/apk/160", game.build!!.apkUrl)
        assertEquals(7L, game.build!!.sizeBytes)
        assertEquals("Notes", game.build!!.releaseNotes)
    }

    @Test
    fun `a broken entry hides only itself, and a game with no version yet still shows`() {
        val games = parse(
            """[{"slug":"broken"},{"slug":"new","name":"New","package_name":"com.example.new","tagline":null,"requirements":null,"icon":null,"build":null}]"""
        )
        assertEquals(listOf("game:new"), games.map { it.app.slug })
        assertNull(games.single().build)
        assertNull(games.single().app.androidBuild!!.requirements)
        assertEquals("", games.single().app.tagline)
    }

    /** The key goes along with a download, so an address outside the games must not become one. */
    @Test
    fun `nothing but Nexus's own game files is sent the key`() {
        for (elsewhere in listOf("https://example.com/a.apk", ".example.com/v1/games/x", "@example.com/v1/games/x", "/v1/me")) {
            assertNull(elsewhere, pop(file = elsewhere).build!!.apkUrl)
            assertNull(elsewhere, pop(icon = elsewhere).app.iconUrl)
        }
        assertTrue(GameArchive.owns("https://connect.harithkavish.com/v1/games/pop/icon"))
        assertFalse(GameArchive.owns("https://connect.harithkavish.com.example.com/v1/games/pop/icon"))
        assertFalse(GameArchive.owns("https://store.harithkavish.com/v1/games/pop/icon"))
    }
}
