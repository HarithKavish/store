package com.harithkavish.store.games

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GameArchiveTest {

    private val catalog = JSONObject(
        """{"schema":1,"games":[
            {"slug":"pop","name":"Pop","tagline":"T","category":"Puzzle","accent":"#ff0000","description":"D",
             "package_name":"com.example.pop","requirements":"Android 5"},
            {"slug":"broken"},
            {"slug":"pop-v2","name":"Pop 2","package_name":"com.example.pop2"}]}"""
    )

    private fun release(tag: String, draft: Boolean = false, prerelease: Boolean = false, state: String = "uploaded", id: Int = 1) =
        JSONObject()
            .put("tag_name", tag).put("draft", draft).put("prerelease", prerelease).put("body", " Notes \n")
            .put("assets", JSONArray().put(JSONObject().put("name", "a.apk").put("state", state).put("size", 7).put("url", GameArchive.API + "releases/assets/$id")))

    @Test
    fun `the newest version goes by Android's number, whatever order GitHub lists them in`() {
        val game = GameArchive.parse(catalog, listOf(release("pop-v1.9-9", id = 9), release("pop-v1.5.3.20-160", id = 160), release("pop-v1.10-10"))).first()
        assertEquals("1.5.3.20", game.build!!.version)
        assertEquals(160L, game.build!!.versionCode)
        assertEquals(GameArchive.API + "releases/assets/160", game.build!!.apkUrl)
        assertEquals(7L, game.build!!.sizeBytes)
        assertEquals("Notes", game.build!!.releaseNotes)
        assertEquals("game:pop", game.app.slug)
        assertEquals("com.example.pop", game.app.androidBuild!!.packageName)
    }

    @Test
    fun `a broken entry hides only itself, and a game with no version yet still shows`() {
        val games = GameArchive.parse(catalog, emptyList())
        assertEquals(listOf("game:pop", "game:pop-v2"), games.map { it.app.slug })
        assertNull(games.first().build)
    }

    @Test
    fun `unfinished releases and other games' are left alone`() {
        assertNull(GameArchive.parseBuild("pop", release("pop-v2.0-2", draft = true)))
        assertNull(GameArchive.parseBuild("pop", release("pop-v2.0-2", prerelease = true)))
        assertNull(GameArchive.parseBuild("pop", release("pop-v2.0-2", state = "starter")))
        assertNull(GameArchive.parseBuild("pop", release("popcorn-v2.0-2")))
        assertNull(GameArchive.parseBuild("pop", release("pop-v2.0")))
    }

    /** The key goes along with a download, so an address outside the archive must not become one. */
    @Test
    fun `a file outside the archive is not a download`() {
        val elsewhere = release("pop-v2.0-2")
        elsewhere.getJSONArray("assets").getJSONObject(0).put("url", "https://example.com/a.apk")
        assertNull(GameArchive.parseBuild("pop", elsewhere)!!.apkUrl)
        assertFalse(GameArchive.owns("https://api.github.com/repos/HarithKavish/game-archive-2/contents/x"))
        assertFalse(GameArchive.owns("https://api.github.com.example.com/repos/HarithKavish/game-archive/"))
    }

    @Test
    fun `reads every page of versions`() {
        val pages = mutableListOf<String>()
        val found = GameArchive.read { url ->
            if ("catalog.json" in url) return@read catalog.toString()
            pages += url.substringAfterLast("page=")
            val from = if (pages.size == 1) 1..100 else 101..101
            JSONArray(from.map { release("pop-v1.$it-$it") }).toString()
        } as Games.Found
        assertEquals(listOf("1", "2"), pages)
        assertEquals(101L, found.games.first().build!!.versionCode)
    }

    @Test
    fun `no network is not a refusal, and a used-up allowance is not one either`() {
        assertEquals(Games.Unreachable, GameArchive.read { throw IOException("offline") })
        assertTrue(GameArchive.isRefusal(401, null))
        assertTrue(GameArchive.isRefusal(404, "4999"))
        assertTrue(GameArchive.isRefusal(403, "4999"))
        assertFalse(GameArchive.isRefusal(403, "0"))
        assertFalse(GameArchive.isRefusal(500, null))
    }
}
