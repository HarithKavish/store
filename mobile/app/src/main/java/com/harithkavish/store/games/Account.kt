package com.harithkavish.store.games

import android.content.Context
import androidx.core.content.edit

/** Somebody signed in. [picture] is a public https address, or null when their account has none. */
data class Person(val name: String, val picture: String?)

/** Who was signed in when Nexus last answered, so that Store also opens without a network. */
object Account {

    private fun prefs(context: Context) = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    /** Null when nobody is signed in. */
    fun read(context: Context): Person? {
        val name = prefs(context).getString("name", null) ?: return null
        return if (GameKey.read(context) == null) null else Person(name, prefs(context).getString("picture", null))
    }

    fun keep(context: Context, person: Person) = prefs(context).edit {
        putString("name", person.name)
        putString("picture", person.picture)
    }

    fun forget(context: Context) = prefs(context).edit { clear() }
}
