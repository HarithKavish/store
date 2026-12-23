package com.harithkavish.store.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.harithkavish.store.R
import com.harithkavish.store.catalog.AppLink
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.catalog.CatalogRepository
import com.harithkavish.store.databinding.ActivityStoreListBinding
import com.harithkavish.store.installed.InstalledAppsResolver
import com.harithkavish.store.update.ApkInstaller
import com.harithkavish.store.update.BatchProgress
import com.harithkavish.store.update.InstallOutcome
import com.harithkavish.store.update.InstallState
import com.harithkavish.store.update.Installs
import com.harithkavish.store.update.SessionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class StoreListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStoreListBinding
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val catalogRepository = CatalogRepository()
    private lateinit var installedApps: InstalledAppsResolver
    private lateinit var apkInstaller: ApkInstaller

    private lateinit var header: HeaderAdapter
    private lateinit var updates: UpdatesAdapter
    private lateinit var loading: LoadingAdapter
    private lateinit var apps: AppAdapter
    private lateinit var message: MessageAdapter

    /** Every app, in catalogue order, before the search and the filter. */
    private var rows: List<AppRowState> = emptyList()
    /** Installs under way, by slug; merged into the rows when they are drawn. */
    private var installStates: Map<String, InstallState> = emptyMap()
    private var query: String = ""
    private var filter: Filter = Filter.ALL
    private var isLoading = false
    /** How far a running group of installs has got. */
    private var batch: BatchProgress? = null
    /** Apps to install as soon as the user has let Store install apps and is back here. */
    private var awaitingPermission: List<String> = emptyList()
    /** Up-front dialogs the user has already brought back once; see [reopenConfirmation]. */
    private val reopened = mutableSetOf<Int>()
    /**
     * A confirmation dialog was just opened. The next one waits until the user is back on
     * this screen, so dialogs never stack.
     */
    private var confirmationOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStoreListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        installedApps = InstalledAppsResolver(packageManager)
        apkInstaller = ApkInstaller(this)

        val icons = IconLoader(scope)
        header = HeaderAdapter(
            onQuery = { query = it; render() },
            onFilter = { filter = it; render() }
        )
        updates = UpdatesAdapter { startUpdateAll() }
        loading = LoadingAdapter()
        apps = AppAdapter(icons, packageName, ::onRowAction, ::openLink)
        message = MessageAdapter()
        savedInstanceState?.getStringArrayList(STATE_EXPANDED)?.let { apps.expanded += it }
        awaitingPermission = savedInstanceState?.getStringArrayList(STATE_AWAITING).orEmpty()
        binding.appList.layoutManager = LinearLayoutManager(this)
        binding.appList.adapter = ConcatAdapter(header, updates, loading, apps, message)
        (binding.appList.itemAnimator as DefaultItemAnimator).apply {
            // Cards change in place. The default cross-fades the old card into the new one on
            // every change, which made it blink with each percent of a download.
            supportsChangeAnimations = false
            addDuration = Motion.QUICK
            removeDuration = 140
            moveDuration = Motion.STANDARD
        }
        // The title sinks back as the page scrolls over it.
        binding.appList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
                val title = header.title ?: return
                val gone = (-((title.parent as View).top) / (72 * resources.displayMetrics.density)).coerceIn(0f, 1f)
                title.alpha = 1f - gone
                title.pivotX = 0f
                title.pivotY = title.height.toFloat()
                title.scaleX = 1f - 0.12f * gone
                title.scaleY = 1f - 0.12f * gone
            }
        })

        binding.swipeRefresh.setColorSchemeColors(getColor(R.color.update))
        binding.swipeRefresh.setProgressBackgroundColorSchemeColor(getColor(R.color.surface_raised))
        binding.swipeRefresh.setOnRefreshListener { loadCatalog() }

        scope.launch {
            Installs.states.collect { states ->
                val finished = installStates.keys - states.keys
                installStates = states
                // An install just ended: re-read installed versions now, so the row goes
                // straight to Open instead of flashing Update first.
                if (finished.isNotEmpty()) refreshInstalledStatuses() else render()
            }
        }
        scope.launch {
            Installs.batch.collect {
                batch = it
                render()
            }
        }
        scope.launch {
            Installs.outcomes.collect { onInstallOutcome(it) }
        }
        scope.launch {
            // Android asked for a confirmation while this screen is in front: show it now.
            Installs.confirmations.collect {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) showNextConfirmation()
            }
        }

        loadCatalog()
    }

    override fun onResume() {
        super.onResume()
        // Installed versions can change any time the user leaves and returns, so re-check
        // on every resume.
        if (rows.isNotEmpty()) refreshInstalledStatuses()
        // One confirmation at a time: the next one shows when the user is back from the last.
        confirmationOpen = false
        showNextConfirmation()
        resumeAwaiting()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_EXPANDED, ArrayList(apps.expanded))
        // Android may end Store's process while the user is changing its permission.
        outState.putStringArrayList(STATE_AWAITING, ArrayList(awaitingPermission))
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun loadCatalog() {
        isLoading = true
        // The first load shows grey cards instead of the spinner.
        binding.swipeRefresh.isRefreshing = rows.isNotEmpty()
        render()
        scope.launch {
            val catalog = runCatching { catalogRepository.fetchCatalog() }.getOrNull()
            if (catalog == null) {
                isLoading = false
                binding.swipeRefresh.isRefreshing = false
                render()
                if (rows.isNotEmpty()) {
                    Toast.makeText(this@StoreListActivity, R.string.catalog_load_failed, Toast.LENGTH_LONG).show()
                }
                return@launch
            }

            // Installed-version lookups are fast, synchronous PackageManager calls;
            // manifest fetches are network calls, run concurrently per app.
            val manifestDeferred = catalog.apps.associateWith { app ->
                val manifestUrl = app.androidBuild?.manifestUrl
                if (manifestUrl != null) async { catalogRepository.fetchManifest(manifestUrl) } else null
            }

            rows = catalog.apps
                .filter { it.androidBuild != null }
                .map { app -> buildRow(app, manifestDeferred[app]?.await()) }

            isLoading = false
            binding.swipeRefresh.isRefreshing = false
            render()
            resumeAwaiting()
        }
    }

    private fun refreshInstalledStatuses() {
        rows = rows.map { it.copy(installedVersion = installedVersionFor(it.app)) }
        render()
    }

    private fun buildRow(app: CatalogApp, manifest: BuildManifest?): AppRowState =
        AppRowState(app = app, manifest = manifest, installedVersion = installedVersionFor(app))

    private fun installedVersionFor(app: CatalogApp): String? =
        app.androidBuild?.packageName?.let { installedApps.installedVersion(it) }

    private fun render() {
        val all = rows.map { row -> installStates[row.app.slug]?.let { row.copy(install = it) } ?: row }
        header.setState(filter, all.count { it.hasUpdate })
        updates.submit(if (query.isBlank()) UpdatesSummary.of(all, batch?.done ?: 0, batch?.total ?: 0) else null)

        // Updates first, so the apps that need you are at the top; otherwise catalogue order.
        val visible = all
            .filter { matchesFilter(it) && matchesQuery(it.app) }
            .sortedByDescending { it.hasUpdate }
        apps.submitList(visible)
        loading.show(isLoading && rows.isEmpty())
        message.submit(
            when {
                visible.isNotEmpty() || (isLoading && rows.isEmpty()) -> null
                rows.isEmpty() -> R.string.catalog_load_failed
                query.isNotBlank() -> R.string.empty_search
                filter == Filter.UPDATES -> R.string.empty_updates
                else -> R.string.empty_installed
            }
        )
    }

    private fun matchesFilter(row: AppRowState): Boolean = when (filter) {
        Filter.ALL -> true
        Filter.UPDATES -> row.hasUpdate
        Filter.INSTALLED -> row.installedVersion != null
    }

    private fun matchesQuery(app: CatalogApp): Boolean {
        if (query.isBlank()) return true
        val haystack = "${app.name} ${app.tagline} ${app.category}".lowercase()
        return haystack.contains(query.trim().lowercase())
    }

    private fun startUpdateAll() {
        val candidates = rows.filter { it.hasUpdate && installStates[it.app.slug] == null }
        if (candidates.isNotEmpty()) install(candidates)
    }

    private fun onRowAction(row: AppRowState) {
        when (row.displayStatus()) {
            AppStatus.NOT_INSTALLED, AppStatus.UPDATE_AVAILABLE -> install(listOf(row))
            AppStatus.UP_TO_DATE, AppStatus.UNKNOWN -> openIfInstalled(row)
            // Brings Android's dialog back if it was dismissed without an answer.
            AppStatus.IN_PROGRESS -> (row.install as? InstallState.NeedsConfirmation)?.let(::reopenConfirmation)
        }
    }

    private fun reopenConfirmation(waiting: InstallState.NeedsConfirmation) {
        Installs.dropConfirmation(waiting.sessionId)
        // Asked a second time and still no answer: this phone's installer does not handle
        // up-front questions, so download now and let it ask at the end.
        if (waiting.beforeDownload && !reopened.add(waiting.sessionId)) Installs.skipApproval(waiting.sessionId)
        else launchConfirmation(waiting.sessionId, waiting.intent, waiting.beforeDownload)
    }

    private fun openLink(link: AppLink) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.href)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.link_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openIfInstalled(row: AppRowState) {
        val packageName = row.app.androidBuild?.packageName ?: return
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            startActivity(intent)
        } else if (row.manifest != null) {
            install(listOf(row))
        }
    }

    /** Downloads and installs [targets] in parallel (see [Installs]). */
    private fun install(targets: List<AppRowState>) {
        val requests = targets.mapNotNull { it.installRequest() }
        if (requests.isEmpty()) {
            targets.firstOrNull()?.let {
                Toast.makeText(this, getString(R.string.no_build_yet, it.app.name), Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!apkInstaller.canRequestInstallPackages()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.install_permission_title)
                .setMessage(R.string.install_permission_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    awaitingPermission = requests.map { it.slug }
                    startActivity(apkInstaller.installPermissionSettingsIntent())
                }
                .show()
            return
        }
        Installs.start(this, requests)
    }

    /** Back from the permission screen: go on with what was asked for, without another tap. */
    private fun resumeAwaiting() {
        if (awaitingPermission.isEmpty() || rows.isEmpty()) return
        val targets = rows.filter { it.app.slug in awaitingPermission }
        awaitingPermission = emptyList()
        if (apkInstaller.canRequestInstallPackages()) install(targets)
    }

    private fun onInstallOutcome(outcome: InstallOutcome) {
        refreshInstalledStatuses()
        val result = outcome.result
        if (result is SessionResult.Failed) {
            val name = rows.firstOrNull { it.app.slug == outcome.slug }?.app?.name ?: outcome.name
            Toast.makeText(this, getString(R.string.install_failed, name, result.reason), Toast.LENGTH_LONG).show()
        }
    }

    private fun showNextConfirmation() {
        if (confirmationOpen) return
        Installs.takeNextConfirmation()?.let { launchConfirmation(it.sessionId, it.intent, it.beforeDownload) }
    }

    private fun launchConfirmation(sessionId: Int, intent: Intent, beforeDownload: Boolean) {
        confirmationOpen = try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            if (beforeDownload) Installs.skipApproval(sessionId)
            else Toast.makeText(this, R.string.installer_missing, Toast.LENGTH_LONG).show()
            false
        }
    }

    private companion object {
        const val STATE_EXPANDED = "expanded"
        const val STATE_AWAITING = "awaitingPermission"
    }
}
