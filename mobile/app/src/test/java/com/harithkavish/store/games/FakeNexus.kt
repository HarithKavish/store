package com.harithkavish.store.games

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.harithkavish.store.games.Nexus.Reply
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import org.json.JSONObject

/** Nexus as `HarithKavish/nexus` answers it: a code works once, with the secret behind its challenge. */
class FakeNexus {

    val keys = mutableSetOf<String>()
    /** Every request, in order. */
    val asked = mutableListOf<String>()
    /** Who the keys belong to, as JSON; null for a key from before Nexus said so. */
    var person: String? = """{"name":"Asha","picture":null}"""
    var games = """[{"slug":"pop","name":"Pop Game","package_name":"com.example.pop","icon":"/v1/games/pop/icon","build":null}]"""
    /** GitHub, behind Nexus, does not answer. */
    var gamesDown = false
    var online = true
    /** Something between the phone and Nexus answers instead of it. */
    var inTheWay = false
    private var challenge: String? = null

    /** This phone, already signed in. */
    fun signedIn() = ApplicationProvider.getApplicationContext<Application>().let {
        keys += "nx_kept"
        GameKey.keep(it, "nx_kept")
        Account.keep(it, Person("Asha", null))
    }

    /** What allowing Store on [page] sends back. */
    fun allow(page: Uri): Uri {
        challenge = page.getQueryParameter("challenge")
        return link("code=one-time&state=${page.getQueryParameter("state")}")
    }

    /** Nexus itself only ever answers the released app; these tests run as the debug one. */
    fun link(query: String): Uri =
        Uri.parse("${ApplicationProvider.getApplicationContext<Application>().packageName}://connected?$query")

    fun answer(method: String, path: String, key: String?, body: JSONObject?): Reply {
        asked += "$method $path"
        if (!online) throw IOException("offline")
        if (inTheWay) return Reply(403, "<html>Just a moment</html>")
        if ("$method $path" == "POST /v1/apps/claim") {
            val asked = challenge.also { challenge = null }
            val sent = MessageDigest.getInstance("SHA-256").digest(body!!.getString("verifier").toByteArray())
            if (body.getString("code") != "one-time" || asked != Base64.getUrlEncoder().withoutPadding().encodeToString(sent)) return no(400)
            return Reply(200, """{"key":"nx_${keys.size}"}""").also { keys += "nx_${keys.size}" }
        }
        if (key !in keys) return no(401)
        return when ("$method $path") {
            "DELETE /v1/me" -> Reply(200, """{"ok":true}""").also { keys -= key!! }
            "GET /v1/me" -> Reply(200, """{"agent":{"name":"Store"},"person":$person,"grants":[]}""")
            "GET /v1/games" -> if (gamesDown) no(502) else Reply(200, """{"games":$games}""")
            else -> no(404)
        }
    }

    private fun no(status: Int) = Reply(status, """{"error":{"code":"no","message":"No."}}""")
}
