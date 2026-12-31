package com.harithkavish.store.games

import android.content.Context
import com.harithkavish.store.catalog.AndroidBuild
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.catalog.CatalogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What asking for the games came to. */
sealed interface Games {
    data class Found(val games: List<Game>) : Games
    /** Nexus no longer lets this phone in. */
    data object Refused : Games
    data object Unreachable : Games
}

/** One game and its newest version; [build] is null when nothing has been published yet. */
data class Game(val app: CatalogApp, val build: BuildManifest?)

/**
 * The games the person signed in may have. They are kept in a private repository
 * (HarithKavish/game-archive), which this app never reads: Nexus does, and passes on the list,
 * the icons and the downloads to whoever holds a key.
 */
object GameArchive {

    private const val PATH = "/v1/games"

    /** Whether [url] is read with this phone's key. Nothing else is ever sent it. */
    fun owns(url: String): Boolean = url.startsWith("${Nexus.ORIGIN}$PATH/")

    suspend fun fetch(context: Context): Games = withContext(Dispatchers.IO) {
        val key = GameKey.read(context) ?: return@withContext Games.Refused
        try {
            Games.Found(parse(Nexus.call("GET", PATH, key, null)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: RefusedException) {
            if (e.isShut) Games.Refused else Games.Unreachable
        } catch (_: Exception) {
            Games.Unreachable
        }
    }

    internal fun parse(answer: JSONObject): List<Game> {
        val games = answer.getJSONArray("games")
        return (0 until games.length()).mapNotNull { i ->
            // One bad entry must not hide the others.
            runCatching { parseGame(games.getJSONObject(i)) }.getOrNull()
        }
    }

    private fun parseGame(json: JSONObject) = Game(
        app = CatalogApp(
            // Installs are tracked by slug, so a game never shares one with an app.
            slug = "game:${json.getString("slug")}",
            name = json.getString("name"),
            tagline = json.words("tagline").orEmpty(),
            category = json.words("category").orEmpty(),
            iconUrl = address(json.words("icon")),
            accent = CatalogRepository.parseColor(json.words("accent").orEmpty()),
            description = json.words("description").orEmpty(),
            androidBuild = AndroidBuild(
                packageName = json.getString("package_name"),
                manifestUrl = null,
                directUrl = null,
                requirements = json.words("requirements")
            )
        ),
        build = json.optJSONObject("build")?.let {
            BuildManifest(
                version = it.getString("version"),
                apkUrl = address(it.words("file")),
                sizeBytes = it.optLong("size"),
                releaseNotes = it.words("notes"),
                versionCode = it.getLong("version_code")
            )
        }
    )

    /** Null for anything that is not one of Nexus's own game files. */
    private fun address(path: String?): String? = path?.let { Nexus.ORIGIN + it }?.takeIf(::owns)

    private fun JSONObject.words(name: String): String? = if (isNull(name)) null else getString(name).trim().ifEmpty { null }
}
