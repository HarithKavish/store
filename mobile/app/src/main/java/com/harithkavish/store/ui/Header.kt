package com.harithkavish.store.ui

import android.view.View
import androidx.core.widget.doAfterTextChanged
import com.harithkavish.store.R
import com.harithkavish.store.databinding.ItemHeaderBinding

/** The part of the page that stays still: title, Personalisation, search box and filter. */
class Header(
    private val views: ItemHeaderBinding,
    onQuery: (String) -> Unit,
    onFilter: (Filter) -> Unit,
    onMode: (Look.Mode) -> Unit,
    onFinish: (Look.Finish) -> Unit
) {
    private val context = views.root.context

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
