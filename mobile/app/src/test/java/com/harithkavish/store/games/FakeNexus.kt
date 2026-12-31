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
    var tokens = 0
    var online = true
    /** Something between the phone and Nexus answers instead of it. */
    var inTheWay = false
    private var challenge: String? = null

    /** What allowing Store on [page] sends back. */
    fun allow(page: Uri): Uri {
        challenge = page.getQueryParameter("challenge")
        return link("code=one-time&state=${page.getQueryParameter("state")}")
    }

    /** Nexus itself only ever answers the released app; these tests run as the debug one. */
    fun link(query: String): Uri =
        Uri.parse("${ApplicationProvider.getApplicationContext<Application>().packageName}://connected?$query")

    fun answer(method: String, path: String, key: String?, body: JSONObject?): Reply {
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
            "POST /v1/github/token" -> {
                check(body.toString() == """{"repositories":["HarithKavish\/game-archive"],"permissions":{"contents":"read"}}""") { body.toString() }
                Reply(200, """{"token":"ghs_${++tokens}"}""")
            }
            else -> no(404)
        }
    }

    private fun no(status: Int) = Reply(status, """{"error":{"code":"no","message":"No."}}""")
}
