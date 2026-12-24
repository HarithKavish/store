package com.harithkavish.store.ui

import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.core.content.edit
import com.harithkavish.store.R

/**
 * How the app looks: light or dark, solid or glassy, chosen under Personalisation. The same
 * choices, keys and colours as My Life and Gallery; the colours are in values/themes.xml.
 */
data class Look(val dark: Boolean, val glassy: Boolean) {

    enum class Mode(val label: Int) { LIGHT(R.string.look_light), DARK(R.string.look_dark), SYSTEM(R.string.look_system) }
    enum class Finish(val label: Int) { SOLID(R.string.look_solid), GLASSY(R.string.look_glassy) }

    val theme: Int
        get() = when {
            dark -> if (glassy) R.style.Look_Dark_Glass else R.style.Look_Dark
            else -> if (glassy) R.style.Look_Light_Glass else R.style.Look_Light
        }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("look", Context.MODE_PRIVATE)

        fun mode(context: Context): Mode =
            Mode.entries.getOrElse(prefs(context).getInt("mode", Mode.SYSTEM.ordinal)) { Mode.SYSTEM }

        fun finish(context: Context): Finish =
            Finish.entries.getOrElse(prefs(context).getInt("finish", Finish.SOLID.ordinal)) { Finish.SOLID }

        fun setMode(context: Context, mode: Mode) = prefs(context).edit { putInt("mode", mode.ordinal) }

        fun setFinish(context: Context, finish: Finish) = prefs(context).edit { putInt("finish", finish.ordinal) }

        /** The look to wear now, with "System" settled by the phone's own setting. */
        fun chosen(context: Context): Look {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val dark = when (mode(context)) {
                Mode.LIGHT -> false
                Mode.DARK -> true
                Mode.SYSTEM -> night == Configuration.UI_MODE_NIGHT_YES
            }
            return Look(dark, finish(context) == Finish.GLASSY)
        }
    }
}

/** A colour of the look this context's screen is wearing. */
@ColorInt
fun Context.lookColor(@AttrRes attr: Int): Int {
    val value = TypedValue()
    check(theme.resolveAttribute(attr, value, true)) { "not a colour of the look: ${resources.getResourceName(attr)}" }
    return value.data
}
