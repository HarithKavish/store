package com.harithkavish.store.ui

import android.widget.TextView
import com.harithkavish.store.R
import com.harithkavish.store.update.InstallState

/**
 * One pill per state, so the action reads at a glance:
 *   Get       -- the website's light pill;
 *   Update    -- the ecosystem's icon blue, the one thing on the screen asking to be pressed;
 *   Open      -- an outline, since the app is already there;
 *   Confirm   -- blue again: Android is waiting for the user in its dialog;
 *   Waiting / 42% / Installing / Soon -- greyed, not pressable.
 */
object ActionButtons {

    fun style(button: TextView, status: AppStatus, install: InstallState? = null) {
        val context = button.context
        val style = when (status) {
            AppStatus.NOT_INSTALLED -> Style(context.getString(R.string.action_get), R.drawable.pill_accent, R.color.on_accent, true)
            AppStatus.UPDATE_AVAILABLE -> Style(context.getString(R.string.action_update), R.drawable.pill_update, R.color.on_update, true)
            AppStatus.UP_TO_DATE -> Style(context.getString(R.string.action_open), R.drawable.pill_outline, R.color.text, true)
            AppStatus.UNKNOWN -> Style(context.getString(R.string.action_soon), R.drawable.pill_disabled, R.color.text_faint, false)
            AppStatus.IN_PROGRESS -> when (install) {
                is InstallState.NeedsConfirmation ->
                    Style(context.getString(R.string.action_confirm), R.drawable.pill_update, R.color.on_update, true)
                is InstallState.Downloading -> {
                    val percent = install.percent
                    val label = if (percent != null) context.getString(R.string.action_percent, percent)
                    else context.getString(R.string.action_downloading)
                    Style(label, R.drawable.pill_disabled, R.color.text_muted, false)
                }
                InstallState.Installing -> Style(context.getString(R.string.action_installing), R.drawable.pill_disabled, R.color.text_muted, false)
                else -> Style(context.getString(R.string.action_waiting), R.drawable.pill_disabled, R.color.text_muted, false)
            }
        }
        button.text = style.text
        button.setBackgroundResource(style.background)
        button.setTextColor(context.getColor(style.textColor))
        button.isEnabled = style.enabled
        button.isClickable = style.enabled
    }

    private data class Style(val text: String, val background: Int, val textColor: Int, val enabled: Boolean)
}
