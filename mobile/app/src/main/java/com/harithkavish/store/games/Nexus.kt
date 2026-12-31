package com.harithkavish.store.games

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

/** Someone said no, as opposed to not answering. */
class RefusedException(val code: Int) : IOException("refused: $code") {
    /** The key itself is turned down, rather than what was asked for with it. */
    val isShut: Boolean get() = code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN
}

/** What asking Nexus who is signed in came to. */
sealed interface Standing {
    data class Known(val person: Person) : Standing
    /** Nobody has signed in here, or Nexus no longer lets this phone in. */
    data object Out : Standing
    data object Unreachable : Standing
}

/**
 * Nexus, where people sign in with their HarithKavish Account and see which apps they let in.
 * Store shows nothing until somebody has.
 *
 * Signing in happens in the browser, and ends with a link only this app can receive. The link
 * carries a one-time code, which is worth nothing without the secret made here before asking. It
 * is traded for Store's own key, kept in [GameKey]. With that key Nexus says who is signed in,
 * and hands out the games they may have ([GameArchive]).
 */
object Nexus {

    const val ORIGIN = "https://connect.harithkavish.com"

    data class Reply(val code: Int, val body: String)

    /** Replaced by tests, which must not reach Nexus. */
    internal var send: (method: String, path: String, key: String?, body: JSONObject?) -> Reply = ::request

    enum class SignIn { DONE, EXPIRED, OFFLINE, NOT_KEPT }

    /** The page to open. Throws when this phone cannot keep a secret. */
    fun begin(context: Context): Uri {
        val verifier = random(32)
        val state = random(16)
        GameKey.keep(context, "$state $verifier", GameKey.PENDING)
        val name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        return Uri.parse("$ORIGIN/apps/connect").buildUpon()
            .appendQueryParameter("app", "store")
            .appendQueryParameter("challenge", encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
            .appendQueryParameter("state", state)
            .appendQueryParameter("device", name ?: Build.MODEL)
            .build()
    }

    /** Whether [link] answers the sign-in this phone started. Any other is left alone. */
    fun answers(context: Context, link: Uri): Boolean {
        val asked = GameKey.read(context, GameKey.PENDING)?.substringBefore(' ') ?: return false
        return link.scheme == context.packageName && link.host == "connected" && link.getQueryParameter("state") == asked
    }

    /** Trades the code in [link] for this phone's key. Reaches the network. */
    fun finish(context: Context, link: Uri): SignIn {
        val verifier = GameKey.read(context, GameKey.PENDING)?.substringAfter(' ') ?: return SignIn.EXPIRED
        val key = try {
            call("POST", "/v1/apps/claim", null, JSONObject().put("code", link.getQueryParameter("code")).put("verifier", verifier))
                .getString("key")
        } catch (_: RefusedException) {
            return SignIn.EXPIRED
        } catch (_: Exception) {
            return SignIn.OFFLINE
        } finally {
            // A code is good for one try.
            GameKey.forget(context, GameKey.PENDING)
        }
        val old = GameKey.read(context)
        val kept = runCatching { GameKey.keep(context, key) }.isSuccess
        // What is no longer used should not stay allowed.
        (if (kept) old else key)?.let(::leave)
        return if (kept) SignIn.DONE else SignIn.NOT_KEPT
    }

    /** Gives up the access [key] has. False when Nexus could not be told. */
    fun leave(key: String): Boolean = try {
        call("DELETE", "/v1/me", key, null)
        true
    } catch (_: Exception) {
        false
    }

    /** Who is signed in on this phone, asked anew. Reaches the network. */
    fun standing(context: Context): Standing {
        val key = GameKey.read(context) ?: return Standing.Out
        return try {
            // A key from before Store showed who is signed in comes with nobody: sign in once more.
            val person = call("GET", "/v1/me", key, null).optJSONObject("person") ?: return Standing.Out
            Standing.Known(Person(person.optString("name"), person.optString("picture").takeIf { it.startsWith("https://") }))
        } catch (e: RefusedException) {
            if (e.isShut) Standing.Out else Standing.Unreachable
        } catch (_: Exception) {
            Standing.Unreachable
        }
    }

    // ---- asking Nexus ----

    internal fun call(method: String, path: String, key: String?, body: JSONObject?): JSONObject {
        val (code, text) = send(method, path, key, body)
        val answer = runCatching { JSONObject(text) }.getOrNull()
        if (code == HttpURLConnection.HTTP_OK && answer != null) return answer
        // Only Nexus's own no is a no. A page from something in between, or a fault, is neither.
        if (code in setOf(400, 401, 403, 404, 409) && answer?.optJSONObject("error") != null) throw RefusedException(code)
        throw IOException("HTTP $code")
    }

    private fun request(method: String, path: String, key: String?, body: JSONObject?): Reply {
        val connection = (URL(ORIGIN + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (key != null) setRequestProperty("Authorization", "Bearer $key")
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            return Reply(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    private fun random(bytes: Int) = encode(ByteArray(bytes).also(SecureRandom()::nextBytes))
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
