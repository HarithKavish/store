package com.harithkavish.store.ui

import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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
import com.harithkavish.store.update.InstallNotes
import com.harithkavish.store.update.InstallOutcome
import com.harithkavish.store.update.InstallState
import com.harithkavish.store.update.Installs
import com.harithkavish.store.update.SessionResult
import java.util.function.Consumer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class StoreListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStoreListBinding
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val catalogRepository = CatalogRepository()
    private lateinit var installedApps: InstalledAppsResolver
    private lateinit var apkInstaller: ApkInstaller

    private lateinit var header: Header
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
    /** What this screen is wearing. */
    private lateinit var look: Look
    /** Told when the phone starts or stops blurring behind windows (battery saver, for one). */
    private var blurWatch: Consumer<Boolean>? = null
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
        look = Look.chosen(this)
        setTheme(look.theme)
        super.onCreate(savedInstanceState)
        binding = ActivityStoreListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        dressWindow()

        installedApps = InstalledAppsResolver(packageManager)
        apkInstaller = ApkInstaller(this)

        val icons = IconLoader(scope)
        header = Header(
            binding.header,
            onQuery = { query = it; render() },
            onFilter = { filter = it; render() },
            onMode = ::chooseMode,
            onFinish = ::chooseFinish
        )
        updates = UpdatesAdapter { startUpdateAll() }
        loading = LoadingAdapter()
        apps = AppAdapter(icons, packageName, ::onRowAction, ::openLink)
        message = MessageAdapter()
        savedInstanceState?.getStringArrayList(STATE_EXPANDED)?.let { apps.expanded += it }
        awaitingPermission = savedInstanceState?.getStringArrayList(STATE_AWAITING).orEmpty()
        filter = Filter.entries[savedInstanceState?.getInt(STATE_FILTER) ?: 0]
        header.setState(filter, updateCount = 0, animate = false)
        header.openChoices(savedInstanceState?.getBoolean(STATE_CHOICES) == true, animate = false)
        // Changing the look restarts the screen; it comes back with its apps already there.
        @Suppress("DEPRECATION")
        (lastCustomNonConfigurationInstance as? Kept)?.let {
            rows = it.rows
            apps.introduced += it.introduced
        }
        binding.appList.layoutManager = LinearLayoutManager(this)
        binding.appList.adapter = ConcatAdapter(updates, loading, apps, message)
        (binding.appList.itemAnimator as DefaultItemAnimator).apply {
            // Cards change in place. The default cross-fades the old card into the new one on
            // every change, which made it blink with each percent of a download.
            supportsChangeAnimations = false
            addDuration = Motion.QUICK
            removeDuration = 140
            moveDuration = Motion.STANDARD
        }
        binding.swipeRefresh.setColorSchemeColors(lookColor(R.attr.storeUpdate))
        binding.swipeRefresh.setProgressBackgroundColorSchemeColor(lookColor(R.attr.storeDialog))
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
        outState.putInt(STATE_FILTER, filter.ordinal)
        outState.putBoolean(STATE_CHOICES, header.choicesOpen)
        // Android may end Store's process while the user is changing its permission.
        outState.putStringArrayList(STATE_AWAITING, ArrayList(awaitingPermission))
    }

    @Deprecated("Deprecated in Java")
    override fun onRetainCustomNonConfigurationInstance(): Any = Kept(rows, apps.introduced)

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurWatch?.let { windowManager.removeCrossWindowBlurEnabledListener(it) }
        }
    }

    // ---- the look ----

    /** The page runs under the status and navigation bars; what is on it keeps clear of them and of the keyboard. */
    private fun dressWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !look.dark
            isAppearanceLightNavigationBars = !look.dark
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        binding.panel.clipToOutline = true
        ViewCompat.setOnApplyWindowInsetsListener(binding.page) { page, insets ->
            val clear = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            page.setPadding(clear.left, clear.top, clear.right, clear.bottom)
            WindowInsetsCompat.CONSUMED
        }

        frost(blurred = false)
        if (look.glassy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Answers at once with how things stand.
            blurWatch = Consumer<Boolean> { frost(it) }.also { windowManager.addCrossWindowBlurEnabledListener(it) }
        }
    }

    /** Glassy: blurs the wallpaper behind the window, or thickens the veil over it where nothing can blur it. */
    private fun frost(blurred: Boolean) {
        if (look.glassy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setBackgroundBlurRadius(if (blurred) (BLUR_DP * resources.displayMetrics.density).toInt() else 0)
        }
        binding.page.setBackgroundColor(lookColor(if (blurred) R.attr.storePage else R.attr.storePageThick))
    }

    private fun chooseMode(mode: Look.Mode) {
        Look.setMode(this, mode)
        afterSlide {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Android is told too, for the launch screen. When that changes anything it
                // restarts this screen itself, before the check in wearChosen.
                getSystemService(UiModeManager::class.java).setApplicationNightMode(
                    when (mode) {
                        Look.Mode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                        Look.Mode.DARK -> UiModeManager.MODE_NIGHT_YES
                        Look.Mode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    }
                )
                delay(400)
            }
            wearChosen()
        }
    }

    private fun chooseFinish(finish: Look.Finish) {
        Look.setFinish(this, finish)
        afterSlide { wearChosen() }
    }

    /** Lets the switch finish sliding first. */
    private fun afterSlide(then: suspend () -> Unit) {
        scope.launch {
            delay(Motion.STANDARD)
            then()
        }
    }

    private fun wearChosen() {
        if (!isFinishing && !isDestroyed && Look.chosen(this) != look) recreate()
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
        rows = rows.map { buildRow(it.app, it.manifest) }
        render()
    }

    private fun buildRow(app: CatalogApp, manifest: BuildManifest?): AppRowState =
        AppRowState(
            app = app, manifest = manifest, installedVersion = installedVersionFor(app),
            lastProblem = InstallNotes.of(this, app.slug)
        )

    private fun installedVersionFor(app: CatalogApp): String? =
        app.androidBuild?.packageName?.let { installedApps.installedVersion(it) }

    private fun render() {
        val all = rows.map { row -> installStates[row.app.slug]?.let { row.copy(install = it) } ?: row }
        header.setState(filter, all.count { it.hasUpdate }, animate = true)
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
            AppStatus.IN_PROGRESS -> when (val install = row.install) {
                // Brings Android's dialog back if it was dismissed without an answer.
                is InstallState.NeedsConfirmation -> reopenConfirmation(install)
                InstallState.Finishing -> Installs.stop(row.app.slug)
                else -> Unit
            }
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
        val name = rows.firstOrNull { it.app.slug == outcome.slug }?.app?.name ?: outcome.name
        val words = when (result) {
            is SessionResult.Failed -> getString(R.string.install_failed, name, result.reason)
            SessionResult.Blocked -> getString(R.string.install_blocked, name)
            else -> return
        }
        Toast.makeText(this, words, Toast.LENGTH_LONG).show()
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

    /** What outlives a restart of the screen. */
    private class Kept(val rows: List<AppRowState>, val introduced: Set<String>)

    private companion object {
        const val STATE_FILTER = "filter"
        const val STATE_CHOICES = "choices"
        const val BLUR_DP = 28
        const val STATE_EXPANDED = "expanded"
        const val STATE_AWAITING = "awaitingPermission"
    }
}
