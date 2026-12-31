package com.harithkavish.store.games

import android.content.Context
import com.harithkavish.store.catalog.AndroidBuild
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.catalog.CatalogRepository
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What asking the game archive came to. */
sealed interface Games {
    data class Found(val games: List<Game>) : Games
    /** This phone has no key to the archive yet. */
    data object NoKey : Games
    /** GitHub turned the key down: wrong, expired, deleted, or not for the archive. */
    data object Refused : Games
    data object Unreachable : Games
}

/** One game and its newest version; [build] is null when nothing has been published yet. */
data class Game(val app: CatalogApp, val build: BuildManifest?)

/**
 * The owner's private games repository, HarithKavish/game-archive. Its catalog.json says which
 * games there are, and each version of a game is a GitHub release with the APK attached, tagged
 * `<slug>-v<version name>-<version code>`. The repository is private, so everything is read
 * through GitHub's API with the key in [GameKey].
 */
object GameArchive {

    const val API = "https://api.github.com/repos/HarithKavish/game-archive/"

    /**
     * GitHub's page for making the key, filled in: one owner, read-only, a year. GitHub offers
     * no way to choose the repository in the link, so the card tells the reader to.
     */
    const val KEY_PAGE = "https://github.com/settings/personal-access-tokens/new" +
        "?name=Store+games&description=Lets+the+Store+app+read+game-archive" +
        "&target_name=HarithKavish&expires_in=366&contents=read"

    /** Replaced by tests, which must not reach GitHub. */
    internal var reader: (url: String, key: String) -> String = ::get

    private const val PER_PAGE = 100
    private const val MAX_PAGES = 10

    /** Whether [url] is read with the key. Nothing else is ever sent it. */
    fun owns(url: String): Boolean = url.startsWith(API)

    internal fun headers(url: String, key: String?): Map<String, String> = buildMap {
        // The file itself, instead of GitHub's description of it.
        put("Accept", if ("/releases/assets/" in url) "application/octet-stream" else "application/vnd.github.raw+json")
        put("X-GitHub-Api-Version", "2022-11-28")
        if (key != null) put("Authorization", "Bearer $key")
    }

    /** Reads the archive with [key], or with this phone's own. */
    suspend fun fetch(context: Context, key: String? = null): Games = withContext(Dispatchers.IO) {
        val used = key ?: GameKey.read(context) ?: return@withContext Games.NoKey
        read { url -> reader(url, used) }
    }

    internal fun read(get: (String) -> String): Games = try {
        val catalog = JSONObject(get(API + "contents/catalog.json"))
        val releases = mutableListOf<JSONObject>()
        for (page in 1..MAX_PAGES) {
            val found = JSONArray(get(API + "releases?per_page=$PER_PAGE&page=$page"))
            (0 until found.length()).mapTo(releases) { found.getJSONObject(it) }
            if (found.length() < PER_PAGE) break
        }
        Games.Found(parse(catalog, releases))
    } catch (_: RefusedException) {
        Games.Refused
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Games.Unreachable
    }

    private fun get(url: String, key: String): String {
        val connection = Http.openWith(url, headers(url, key)) {
            connectTimeout = 10_000
            readTimeout = 10_000
        }
        try {
            val code = connection.responseCode
            if (isRefusal(code, connection.getHeaderField("X-RateLimit-Remaining"))) throw RefusedException()
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** GitHub answers 404, not 403, for a private repository the key does not cover. */
    internal fun isRefusal(code: Int, requestsLeft: String?): Boolean =
        code == 401 || code == 404 || (code == 403 && requestsLeft != "0")

    internal fun parse(catalog: JSONObject, releases: List<JSONObject>): List<Game> {
        val games = catalog.optJSONArray("games") ?: return emptyList()
        return (0 until games.length()).mapNotNull { i ->
            // One bad entry must not hide the others.
            runCatching { parseGame(games.getJSONObject(i), releases) }.getOrNull()
        }
    }

    private fun parseGame(json: JSONObject, releases: List<JSONObject>): Game {
        val slug = json.getString("slug")
        return Game(
            app = CatalogApp(
                // Installs are tracked by slug, so a game never shares one with an app.
                slug = "game:$slug",
                name = json.getString("name"),
                tagline = json.optString("tagline"),
                category = json.optString("category"),
                iconUrl = API + "contents/games/$slug/icon.png",
                accent = CatalogRepository.parseColor(json.optString("accent")),
                description = json.optString("description"),
                androidBuild = AndroidBuild(
                    packageName = json.getString("package_name"),
                    manifestUrl = null,
                    directUrl = null,
                    requirements = json.optString("requirements").ifBlank { null }
                )
            ),
            build = releases.mapNotNull { parseBuild(slug, it) }.maxByOrNull { it.versionCode ?: 0 }
        )
    }

    /** The build a release holds, or null when it is another game's, unfinished, or has no APK. */
    internal fun parseBuild(slug: String, release: JSONObject): BuildManifest? {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val tag = release.optString("tag_name")
        val match = Regex(Regex.escape(slug) + "-v(.+)-(\\d+)").matchEntire(tag) ?: return null
        val assets = release.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") && it.optString("state") == "uploaded" } ?: return null
        return BuildManifest(
            version = match.groupValues[1],
            apkUrl = apk.getString("url").takeIf(::owns),
            sizeBytes = apk.optLong("size"),
            releaseNotes = if (release.isNull("body")) null else release.optString("body").trim().ifEmpty { null },
            versionCode = match.groupValues[2].toLongOrNull() ?: return null
        )
    }

    private class RefusedException : IOException()
}
