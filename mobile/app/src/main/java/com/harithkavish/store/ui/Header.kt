package com.harithkavish.store.ui

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.harithkavish.store.R
import com.harithkavish.store.databinding.ItemHeaderBinding
import com.harithkavish.store.games.Person
import kotlinx.coroutines.Job

/** The part of the page that stays still: title, Personalisation, who is signed in, search box and filter. */
class Header(
    private val views: ItemHeaderBinding,
    private val icons: IconLoader,
    onQuery: (String) -> Unit,
    onFilter: (Filter) -> Unit,
    onMode: (Look.Mode) -> Unit,
    onFinish: (Look.Finish) -> Unit,
    private val onSignIn: () -> Unit,
    private val onSignOut: () -> Unit
) {
    private val context = views.root.context

    private var person: Person? = null
    private var picture: Job? = null

    val choicesOpen: Boolean get() = views.lookChoices.isExpanded

    init {
        showClear(show = false, animate = false)
        views.searchField.doAfterTextChanged {
            val query = it?.toString().orEmpty()
            showClear(query.isNotEmpty(), animate = true)
            onQuery(query)
        }
        views.searchClear.setOnClickListener { views.searchField.setText("") }
        views.filters.onSelect = { onFilter(Filter.entries[it]) }

        views.profile.sinkOnPress(depth = 0.9f)
        views.profile.setOnClickListener { openAccount() }
        describe()

        views.lookButton.sinkOnPress(depth = 0.9f)
        views.lookButton.setOnClickListener { openChoices(!choicesOpen, animate = true) }
        views.lookMode.setLabels(Look.Mode.entries.map { context.getString(it.label) })
        views.lookMode.select(Look.mode(context).ordinal, animate = false)
        views.lookMode.onSelect = {
            views.lookMode.select(it, animate = true)
            onMode(Look.Mode.entries[it])
        }
        views.lookFinish.setLabels(Look.Finish.entries.map { context.getString(it.label) })
        views.lookFinish.select(Look.finish(context).ordinal, animate = false)
        views.lookFinish.onSelect = {
            views.lookFinish.select(it, animate = true)
            onFinish(Look.Finish.entries[it])
        }
    }

    fun openChoices(open: Boolean, animate: Boolean) = views.lookChoices.setExpanded(open, animate)

    /** Shows [next] in the corner, or an empty circle for nobody. */
    fun setPerson(next: Person?) {
        // Nobody signed in has nothing to search.
        views.search.isVisible = next != null
        views.filters.isVisible = next != null
        if (next == person) return
        person = next
        views.profile.initial = next?.name?.trim()?.take(1)?.uppercase().orEmpty()
        picture = icons.load(views.profile, next?.picture, picture)
        describe()
    }

    private fun describe() {
        views.profile.contentDescription =
            person?.let { context.getString(R.string.account_of, it.name) } ?: context.getString(R.string.account_none)
    }

    private fun openAccount() {
        val who = person
        PopupMenu(context, views.profile, Gravity.END).run {
            if (who == null) {
                menu.add(R.string.sign_in).setOnMenuItemClickListener { onSignIn(); true }
            } else {
                if (who.name.isNotBlank()) menu.add(muted(who.name)).isEnabled = false
                menu.add(R.string.sign_out).setOnMenuItemClickListener { onSignOut(); true }
            }
            show()
        }
    }

    /** Says whose account it is; it is not something to tap. */
    private fun muted(name: String) = SpannableString(name).apply {
        setSpan(ForegroundColorSpan(context.lookColor(R.attr.storeTextMuted)), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
    }

    fun clearSearch() = views.searchField.setText("")

    fun setState(section: Section, filter: Filter, updateCount: Int, animate: Boolean) {
        views.searchField.setHint(if (section == Section.GAMES) R.string.search_hint_games else R.string.search_hint)
        views.filters.setLabels(listOf(
            context.getString(R.string.filter_all),
            if (updateCount > 0) context.getString(R.string.filter_updates_count, updateCount)
            else context.getString(R.string.filter_updates),
            context.getString(R.string.filter_installed)
        ))
        views.filters.select(filter.ordinal, animate)
    }

    private fun showClear(show: Boolean, animate: Boolean) {
        val view = views.searchClear
        val target = if (show) 1f else 0f
        view.isClickable = show
        view.importantForAccessibility =
            if (show) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        view.animate().alpha(target).scaleX(target).scaleY(target)
            .setDuration(if (animate) Motion.QUICK else 0).start()
    }
}
