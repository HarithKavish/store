package com.harithkavish.store.ui

import android.view.View
import android.widget.TextView
import com.harithkavish.store.R

/** The two halves of Store. */
enum class Section { APPS, GAMES }

/** Asks to sign in, when this phone cannot read the private game archive. */
class ConnectAdapter(private val onSignIn: () -> Unit) : SingleAdapter(R.layout.item_connect) {

    /** [problem] is a string to show in place of nothing; [busy] while a sign-in is being finished. */
    data class State(val problem: Int?, val busy: Boolean)

    private var state = State(null, false)

    override fun onCreate(view: View) {
        view.findViewById<View>(R.id.connectSignIn).setOnClickListener { if (!state.busy) onSignIn() }
    }

    fun submit(next: State?) {
        if (next != null) state = next
        update(show = next != null)
    }

    override fun bind(view: View, animate: Boolean) {
        val problem = view.findViewById<TextView>(R.id.connectProblem)
        problem.visibility = if (state.problem == null) View.GONE else View.VISIBLE
        state.problem?.let(problem::setText)
        view.findViewById<TextView>(R.id.connectSignIn).run {
            setText(if (state.busy) R.string.connect_busy else R.string.connect_sign_in)
            isEnabled = !state.busy
        }
    }
}

/** The quiet way out, under the games. */
class DisconnectAdapter(private val onDisconnect: () -> Unit) : SingleAdapter(R.layout.item_disconnect) {

    override fun onCreate(view: View) = view.findViewById<View>(R.id.disconnect).setOnClickListener { onDisconnect() }

    fun show(connected: Boolean) = update(connected)

    override fun bind(view: View, animate: Boolean) = Unit
}
