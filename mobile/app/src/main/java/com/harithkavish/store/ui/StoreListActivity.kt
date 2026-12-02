package com.harithkavish.store.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import com.harithkavish.store.R
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.catalog.CatalogRepository
import com.harithkavish.store.databinding.ActivityStoreListBinding
import com.harithkavish.store.installed.InstalledAppsResolver
import com.harithkavish.store.update.ApkInstaller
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
    private lateinit var banner: UpdatesBannerAdapter
    private lateinit var featured: FeaturedAdapter
    private lateinit var section: SectionAdapter
    private lateinit var apps: AppAdapter

    /** Every app, in catalogue order, before the search and the filter. */
    private var rows: List<AppRowState> = emptyList()
    /** Installs under way, by slug; merged into the rows when they are drawn. */
    private var installStates: Map<String, InstallState> = emptyMap()
    private var query: String = ""
    private var filter: Filter = Filter.ALL
    /** "Installed 1 of 3" while a group of installs runs. */
    private var updateAllProgress: String? = null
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
        banner = UpdatesBannerAdapter { startUpdateAll() }
        featured = FeaturedAdapter(icons) { onRowAction(it) }
        section = SectionAdapter()
        apps = AppAdapter(icons) { onRowAction(it) }
        binding.appList.layoutManager = LinearLayoutManager(this)
        binding.appList.adapter = ConcatAdapter(header, banner, featured, section, apps)
        binding.appList.itemAnimator?.changeDuration = 120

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
            Installs.batch.collect { batch ->
                updateAllProgress = batch?.let { getString(R.string.update_all_progress, it.done, it.total) }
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
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun loadCatalog() {
        binding.swipeRefresh.isRefreshing = true
        scope.launch {
            val catalog = runCatching { catalogRepository.fetchCatalog() }.getOrNull()
            if (catalog == null) {
                binding.swipeRefresh.isRefreshing = false
                Toast.makeText(this@StoreListActivity, R.string.catalog_load_failed, Toast.LENGTH_LONG).show()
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

            binding.swipeRefresh.isRefreshing = false
            render()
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
        val updates = all.filter { it.hasUpdate }
        header.setState(filter, updates.size)
        banner.submit(if (filter == Filter.INSTALLED) emptyList() else updates, updateAllProgress)

        val browsing = filter == Filter.ALL && query.isBlank()
        // The website's featured app: the catalogue's first featured entry.
        featured.submit(if (browsing) all.firstOrNull { it.app.featured } else null)

        // Updates first, so the apps that need you are at the top; otherwise catalogue order.
        val visible = all
            .filter { matchesFilter(it) && matchesQuery(it.app) }
            .sortedByDescending { it.hasUpdate }
        apps.submitList(visible)
        section.submit(
            if (visible.isEmpty()) null else when (filter) {
                Filter.ALL -> R.string.section_all
                Filter.UPDATES -> R.string.section_updates
                Filter.INSTALLED -> R.string.section_installed
            }
        )

        val empty = rows.isNotEmpty() && visible.isEmpty()
        binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        binding.emptyView.setText(
            when {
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
            AppStatus.IN_PROGRESS -> (row.install as? InstallState.NeedsConfirmation)?.let {
                Installs.dropConfirmation(it.sessionId)
                launchConfirmation(it.intent)
            }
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
                    startActivity(apkInstaller.installPermissionSettingsIntent())
                }
                .show()
            return
        }
        Installs.start(this, requests)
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
        Installs.takeNextConfirmation()?.let { launchConfirmation(it.intent) }
    }

    private fun launchConfirmation(intent: Intent) {
        confirmationOpen = try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.installer_missing, Toast.LENGTH_LONG).show()
            false
        }
    }
}
