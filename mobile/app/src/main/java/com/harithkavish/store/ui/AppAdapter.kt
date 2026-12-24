package com.harithkavish.store.ui

import android.content.Context
import android.graphics.Typeface
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import com.harithkavish.store.catalog.AppLink
import com.harithkavish.store.update.InstallState
import kotlinx.coroutines.Job

/**
 * The app cards. Tapping a card opens it in place to show everything about the app; the
 * button does the app's one action.
 *
 * A card is bound in full only when it comes to stand for a different app. Everything that
 * changes while it is on screen (an install's progress, a new version) goes through
 * [bindLive], which updates the same views in place, so nothing is redrawn from scratch.
 */
class AppAdapter(
    private val icons: IconLoader,
    /** Store's own package: its card describes the version, not the app the reader is in. */
    private val selfPackage: String,
    private val onAction: (AppRowState) -> Unit,
    private val onLink: (AppLink) -> Unit
) : ListAdapter<AppRowState, AppAdapter.ViewHolder>(Diff) {

    internal object Diff : DiffUtil.ItemCallback<AppRowState>() {
        override fun areItemsTheSame(old: AppRowState, new: AppRowState) = old.app.slug == new.app.slug
        override fun areContentsTheSame(old: AppRowState, new: AppRowState) = old == new
        override fun getChangePayload(old: AppRowState, new: AppRowState): Any? =
            if (old.app == new.app) LIVE else null
    }

    /** The open cards, by slug. */
    val expanded = mutableSetOf<String>()
    /** Cards that have already made their entrance. */
    val introduced = mutableSetOf<String>()

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val card: View = view.findViewById(R.id.appCard)
        val summary: View = view.findViewById(R.id.appSummary)
        val icon: AppIconView = view.findViewById(R.id.appIcon)
        val name: TextView = view.findViewById(R.id.appName)
        val chevron: View = view.findViewById(R.id.appChevron)
        val tagline: TextView = view.findViewById(R.id.appTagline)
        val status: TextView = view.findViewById(R.id.appStatus)
        val action: ActionButton = view.findViewById(R.id.appAction)
        val expander: ExpandLayout = view.findViewById(R.id.appExpander)
        val details: LinearLayout = view.findViewById(R.id.appDetails)
        val background = CardBackground(view.context)
        var iconJob: Job? = null
        /** The row on show, always the latest: the listeners read it when tapped. */
        var row: AppRowState? = null
        /** What the details were last built from. */
        var detailsOf: AppRowState? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val h = ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))
        h.card.background = h.background
        h.expander.onFraction = {
            h.background.glow = it
            h.chevron.rotation = 180f * it
        }
        h.action.setOnClickListener { h.row?.let(onAction) }
        h.summary.setOnClickListener { toggle(h) }
        h.summary.sinkOnPress(target = h.card, depth = 0.98f)
        h.summary.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                val label = if (h.expander.isExpanded) R.string.less_about else R.string.more_about
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLICK, host.context.getString(label, h.row?.app?.name)
                ))
            }
        }
        return h
    }

    private fun toggle(h: ViewHolder) {
        val row = h.row ?: return
        val open = expanded.add(row.app.slug)
        if (!open) expanded.remove(row.app.slug)
        if (open) bindDetails(h, row)
        h.expander.setExpanded(open, animate = true)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val row = getItem(position)
        holder.background.accent = row.app.accent ?: holder.itemView.context.lookColor(R.attr.storeUpdate)
        holder.name.text = row.app.name
        val open = row.app.slug in expanded
        bindLive(holder, row, animate = false)
        if (open) bindDetails(holder, row)
        holder.expander.setExpanded(open, animate = false)
        holder.iconJob = icons.load(holder.icon, row.app.iconUrl, holder.iconJob)
        introduce(holder, row.app.slug, position)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty() || payloads.any { it != LIVE }) {
            onBindViewHolder(holder, position)
        } else {
            val row = getItem(position)
            bindLive(holder, row, animate = true)
            if (holder.expander.isExpanded) bindDetails(holder, row)
        }
    }

    /** The first time an app appears it rises into place, each card a beat after the one above. */
    private fun introduce(holder: ViewHolder, slug: String, position: Int) {
        val card = holder.card
        card.animate().cancel()
        card.scaleX = 1f
        card.scaleY = 1f
        if (!introduced.add(slug) || !Motion.enabled) {
            card.alpha = 1f
            card.translationY = 0f
            return
        }
        card.alpha = 0f
        card.translationY = 36 * card.resources.displayMetrics.density
        card.animate().alpha(1f).translationY(0f)
            .setStartDelay(position.coerceAtMost(8) * 45L)
            .setDuration(Motion.EXPRESSIVE)
            .setInterpolator(Motion.settle)
            // The delay would otherwise stay with the view and hold up its press animation.
            .withEndAction { card.animate().startDelay = 0 }
            .start()
    }

    private fun bindLive(h: ViewHolder, row: AppRowState, animate: Boolean) {
        h.row = row
        val context = h.itemView.context
        h.icon.setRing(ringFor(row.install), animate)
        val isSelf = row.app.androidBuild?.packageName == selfPackage
        h.action.show(actionLook(context, row, isSelf), animate)
        setTextIfChanged(h.tagline, if (isSelf) context.getString(R.string.this_app) else row.app.tagline)
        setTextIfChanged(h.status, statusLine(context, row))
        h.status.setTextColor(context.lookColor(if (row.hasUpdate || row.install != null) R.attr.storeUpdate else R.attr.storeTextFaint))
    }

    private fun setTextIfChanged(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }

    /** Everything about the app, built when the card first opens and when its versions change. */
    private fun bindDetails(h: ViewHolder, row: AppRowState) {
        val key = row.copy(install = null)
        if (h.detailsOf == key) return
        h.detailsOf = key
        val box = h.details
        val context = box.context
        box.removeAllViews()

        row.manifest?.releaseNotes?.let {
            heading(box, context.getString(R.string.whats_new, row.manifest.version))
            paragraph(box, it)
        }
        if (row.app.androidBuild?.packageName != selfPackage) {
            if (row.app.description.isNotBlank()) {
                heading(box, context.getString(R.string.about))
                paragraph(box, row.app.description)
            }
            row.app.features.forEach { feature ->
                text(box, feature.title, 14f, R.attr.storeText, top = 14, bold = true)
                text(box, feature.detail, 14f, R.attr.storeTextMuted, top = 2)
            }
        }
        heading(box, context.getString(R.string.details))
        facts(context, row).forEach { (label, value) -> fact(box, label, value) }
        row.app.links.forEach { link ->
            val view = text(box, link.label, 14f, R.attr.storeUpdate, top = 8, bold = true)
            view.setBackgroundResource(R.drawable.bg_link)
            val pad = view.dp(14)
            view.setPadding(pad, view.dp(10), pad, view.dp(10))
            (view.layoutParams as LinearLayout.LayoutParams).width = ViewGroup.LayoutParams.WRAP_CONTENT
            view.setOnClickListener { onLink(link) }
        }
    }

    private fun facts(context: Context, row: AppRowState): List<Pair<String, String>> = listOfNotNull(
        row.installedVersion?.let { context.getString(R.string.fact_installed) to it },
        row.manifest?.let { context.getString(R.string.fact_latest) to it.version },
        row.manifest?.sizeBytes?.takeIf { it > 0 }
            ?.let { context.getString(R.string.fact_size) to Formatter.formatShortFileSize(context, it) },
        row.app.category.takeIf { it.isNotBlank() }?.let { context.getString(R.string.fact_category) to it },
        row.app.androidBuild?.requirements?.let { context.getString(R.string.fact_requires) to it },
        row.lastProblem?.let { context.getString(R.string.fact_problem) to it }
    )

    private fun heading(box: LinearLayout, value: String) {
        val view = text(box, value, 16f, R.attr.storeText, top = if (box.childCount == 0) 6 else 22, bold = true)
        ViewCompat.setAccessibilityHeading(view, true)
    }

    private fun paragraph(box: LinearLayout, value: String) {
        text(box, value, 14f, R.attr.storeTextMuted, top = 6)
    }

    private fun text(box: LinearLayout, value: String, size: Float, color: Int, top: Int, bold: Boolean = false): TextView {
        val view = androidx.appcompat.widget.AppCompatTextView(box.context)
        view.text = value
        view.textSize = size
        view.setTextColor(box.context.lookColor(color))
        view.setLineSpacing(0f, 1.2f)
        if (bold) view.typeface = MEDIUM
        box.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = view.dp(top) })
        return view
    }

    private fun fact(box: LinearLayout, label: String, value: String) {
        val line = LayoutInflater.from(box.context).inflate(R.layout.item_fact, box, false)
        line.findViewById<TextView>(R.id.factLabel).text = label
        line.findViewById<TextView>(R.id.factValue).text = value
        box.addView(line)
    }

    private fun View.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onViewRecycled(holder: ViewHolder) {
        holder.iconJob?.cancel()
    }

    companion object {
        /** Payload: the same app, with a new install state or version. */
        internal const val LIVE = "live"

        private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        private fun ringFor(install: InstallState?): AppIconView.Ring = when (install) {
            null -> AppIconView.Ring.None
            is InstallState.Downloading ->
                install.fraction?.let { AppIconView.Ring.Amount(it) } ?: AppIconView.Ring.Busy
            else -> AppIconView.Ring.Busy
        }

        internal fun actionLook(context: Context, row: AppRowState, isSelf: Boolean = false): ActionButton.Look {
            fun look(text: Int, tone: ActionButton.Tone, enabled: Boolean, progress: Float? = null) =
                ActionButton.Look(context.getString(text), tone, enabled, progress)
            return when (row.displayStatus()) {
                AppStatus.NOT_INSTALLED -> look(R.string.action_get, ActionButton.Tone.GET, true)
                AppStatus.UPDATE_AVAILABLE -> look(R.string.action_update, ActionButton.Tone.UPDATE, true)
                // Store is already open.
                AppStatus.UP_TO_DATE -> if (isSelf) look(R.string.action_current, ActionButton.Tone.NONE, false)
                else look(R.string.action_open, ActionButton.Tone.OPEN, true)
                AppStatus.UNKNOWN -> look(R.string.action_soon, ActionButton.Tone.NONE, false)
                AppStatus.IN_PROGRESS -> when (val install = row.install) {
                    InstallState.Finishing -> look(R.string.action_stop, ActionButton.Tone.OPEN, true)
                    is InstallState.NeedsConfirmation -> look(R.string.action_confirm, ActionButton.Tone.UPDATE, true)
                    is InstallState.Downloading -> ActionButton.Look(
                        context.getString(R.string.action_percent, install.percent ?: 0),
                        ActionButton.Tone.BUSY, false, install.fraction ?: 0f
                    )
                    InstallState.Installing -> look(R.string.action_installing, ActionButton.Tone.BUSY, false, 1f)
                    else -> look(R.string.action_waiting, ActionButton.Tone.BUSY, false)
                }
            }
        }

        /** The small line under the tagline. Always one line, so a card never changes height as it installs. */
        internal fun statusLine(context: Context, row: AppRowState): String {
            fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
            val version = row.manifest?.version
            return when (val install = row.install) {
                is InstallState.Downloading ->
                    if (install.total > 0) context.getString(R.string.status_bytes, size(install.bytes), size(install.total))
                    else size(install.bytes)
                InstallState.Installing -> context.getString(R.string.status_installing)
                InstallState.Finishing -> context.getString(R.string.status_finishing)
                is InstallState.NeedsConfirmation -> context.getString(R.string.status_confirm)
                InstallState.Queued -> context.getString(R.string.status_queued)
                null -> when {
                    row.hasUpdate -> context.getString(R.string.status_update, row.installedVersion, version)
                    row.installedVersion != null -> context.getString(R.string.status_installed, row.installedVersion)
                    row.manifest == null -> context.getString(R.string.status_no_build)
                    row.manifest.sizeBytes > 0 && row.app.category.isNotBlank() ->
                        context.getString(R.string.status_available, row.app.category, size(row.manifest.sizeBytes))
                    else -> row.app.category
                }
            }
        }
    }
}
