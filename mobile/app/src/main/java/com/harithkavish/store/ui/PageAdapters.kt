package com.harithkavish.store.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import com.harithkavish.store.update.InstallState

/** Which apps the list shows. */
enum class Filter { ALL, UPDATES, INSTALLED }

/** One view that is either on the page or not, and that changes in place while it is there. */
abstract class SingleAdapter(private val layout: Int) : RecyclerView.Adapter<SingleAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

    private var shown = false
    private var current: View? = null

    protected abstract fun bind(view: View, animate: Boolean)
    protected open fun onCreate(view: View) = Unit

    /** Shows, hides or refreshes the view. Refreshing touches the live view and never rebinds it. */
    protected fun update(show: Boolean) {
        val was = shown
        shown = show
        when {
            was && show -> current?.let { bind(it, animate = true) }
            was -> notifyItemRemoved(0)
            show -> notifyItemInserted(0)
        }
    }

    override fun getItemCount() = if (shown) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        onCreate(view)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        current = holder.itemView
        bind(holder.itemView, animate = false)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        if (current === holder.itemView) current = null
    }
}

/**
 * The title, search box and filter. It is never rebound, so the search box keeps its focus
 * and cursor while the list below it changes on every keystroke.
 */
class HeaderAdapter(
    private val onQuery: (String) -> Unit,
    private val onFilter: (Filter) -> Unit
) : SingleAdapter(R.layout.item_header) {

    private var filter = Filter.ALL
    private var updateCount = 0
    private var query = ""
    /** The title, for the activity to fade as the page scrolls. */
    var title: View? = null
        private set

    init { update(show = true) }

    override fun onCreate(view: View) {
        title = view.findViewById(R.id.pageTitle)
        val search: EditText = view.findViewById(R.id.searchField)
        val clear: View = view.findViewById(R.id.searchClear)
        // If RecyclerView ever recreates the header, it comes back with the search still in it.
        search.setText(query)
        showClear(clear, query.isNotEmpty(), animate = false)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                showClear(clear, query.isNotEmpty(), animate = true)
                onQuery(query)
            }
        })
        clear.setOnClickListener { search.setText("") }
        view.findViewById<SegmentedControl>(R.id.filters).onSelect = { onFilter(Filter.entries[it]) }
    }

    private fun showClear(view: View, show: Boolean, animate: Boolean) {
        val target = if (show) 1f else 0f
        view.isClickable = show
        view.importantForAccessibility =
            if (show) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        view.animate().alpha(target).scaleX(target).scaleY(target)
            .setDuration(if (animate) Motion.QUICK else 0).start()
    }

    fun setState(filter: Filter, updateCount: Int) {
        this.filter = filter
        this.updateCount = updateCount
        update(show = true)
    }

    override fun bind(view: View, animate: Boolean) {
        val context = view.context
        view.findViewById<SegmentedControl>(R.id.filters).run {
            setLabels(listOf(
                context.getString(R.string.filter_all),
                if (updateCount > 0) context.getString(R.string.filter_updates_count, updateCount)
                else context.getString(R.string.filter_updates),
                context.getString(R.string.filter_installed)
            ))
            select(filter.ordinal, animate)
        }
    }
}

/** What "Update all" says: how many apps, and how far a running group has got. */
data class UpdatesSummary(val names: List<String>, val done: Int, val total: Int, val fraction: Float?) {
    companion object {
        /**
         * Null when there is nothing to offer: a single update has its own button on its card,
         * so the summary is for two or more, or for a group already running.
         */
        fun of(rows: List<AppRowState>, done: Int, total: Int): UpdatesSummary? {
            val updates = rows.filter { it.hasUpdate }
            val running = total > 1
            if (updates.size < 2 && !running) return null
            val names = (if (running) rows.filter { it.install != null } else updates).map { it.app.name }
            if (!running) return UpdatesSummary(names, 0, 0, null)
            // Finished apps count whole; the ones still going count for what they have so far.
            val partial = rows.sumOf {
                when (val install = it.install) {
                    is InstallState.Downloading -> (install.fraction ?: 0f) * DOWNLOAD_SHARE
                    InstallState.Installing -> DOWNLOAD_SHARE
                    else -> 0.0
                }
            }
            return UpdatesSummary(names, done, total, ((done + partial) / total).toFloat().coerceIn(0f, 1f))
        }

        private const val DOWNLOAD_SHARE = 0.9
    }
}

/** "3 updates · Update all", which fills up as the group installs. */
class UpdatesAdapter(private val onUpdateAll: () -> Unit) : SingleAdapter(R.layout.item_updates) {

    private var summary: UpdatesSummary? = null

    override fun onCreate(view: View) {
        view.findViewById<View>(R.id.updatesAction).setOnClickListener { onUpdateAll() }
    }

    fun submit(next: UpdatesSummary?) {
        if (next == summary) return
        // Keep the last words while the view leaves.
        if (next != null) summary = next
        update(show = next != null)
        if (next == null) summary = null
    }

    override fun bind(view: View, animate: Boolean) {
        val s = summary ?: return
        val res = view.resources
        val running = s.fraction != null
        view.findViewById<TextView>(R.id.updatesTitle).text =
            if (running) res.getString(R.string.installing_apps)
            else res.getQuantityString(R.plurals.updates_available, s.names.size, s.names.size)
        view.findViewById<TextView>(R.id.updatesNames).text = s.names.joinToString(", ")
        view.findViewById<ActionButton>(R.id.updatesAction).show(
            if (running) ActionButton.Look(res.getString(R.string.update_all_progress, s.done, s.total), ActionButton.Tone.BUSY, false, s.fraction)
            else ActionButton.Look(res.getString(R.string.update_all), ActionButton.Tone.UPDATE, true),
            animate
        )
    }
}

/** Grey cards that breathe while the catalogue loads for the first time. */
class LoadingAdapter : SingleAdapter(R.layout.item_loading) {

    fun show(loading: Boolean) = update(loading)

    override fun bind(view: View, animate: Boolean) {
        if (!animate) breathe(view)
    }

    private fun breathe(view: View) {
        if (!Motion.enabled) return
        view.alpha = 1f
        val pulse = android.animation.ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.45f).apply {
            duration = 800
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = pulse.start()
            override fun onViewDetachedFromWindow(v: View) {
                pulse.cancel()
                v.removeOnAttachStateChangeListener(this)
            }
        })
        if (view.isAttachedToWindow) pulse.start()
    }
}

/** What the page says when there are no cards to show. */
class MessageAdapter : SingleAdapter(R.layout.item_message) {

    private var message = 0

    fun submit(message: Int?) {
        if (message != null) this.message = message
        update(show = message != null)
    }

    override fun bind(view: View, animate: Boolean) {
        view.findViewById<TextView>(R.id.message).setText(message)
    }
}
