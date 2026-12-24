package com.harithkavish.store.update

import android.content.Context
import androidx.core.content.edit

/**
 * Android's own words for the last install that failed, per app, shown under Details until one
 * works. Its message is the only thing that tells one refusal from another, and a toast is gone
 * before anyone can read it.
 */
object InstallNotes {
    private fun prefs(context: Context) = context.getSharedPreferences("install_notes", Context.MODE_PRIVATE)

    fun of(context: Context, slug: String): String? = prefs(context).getString(slug, null)

    fun keep(context: Context, slug: String, note: String?) = prefs(context).edit { putString(slug, note) }

    /** What to keep of a final status: nothing when it worked or the user said no. */
    fun wordsFor(result: SessionResult, message: String?): String? = when (result) {
        SessionResult.Installed, SessionResult.Cancelled -> null
        // Leaves out the path of Android's temporary copy.
        else -> message?.substringBefore(" for file:")?.trim()?.take(200)?.ifBlank { null } ?: "No reason given"
    }
}
