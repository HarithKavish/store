package com.harithkavish.store.ui

import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.catalog.SemVer
import com.harithkavish.store.update.InstallRequest
import com.harithkavish.store.update.InstallState

enum class AppStatus { NOT_INSTALLED, UPDATE_AVAILABLE, UP_TO_DATE, UNKNOWN, IN_PROGRESS }

data class AppRowState(
    val app: CatalogApp,
    val manifest: BuildManifest?,
    val installedVersion: String?,
    /** The install under way for this app: queued, downloading, installing or waiting on the user. */
    val install: InstallState? = null,
    /** What Android said when the last try failed, until one works. */
    val lastProblem: String? = null,
    val installedCode: Long? = null
) {
    val status: AppStatus
        get() = when {
            install != null -> AppStatus.IN_PROGRESS
            app.androidBuild?.packageName == null -> AppStatus.UNKNOWN
            manifest == null -> AppStatus.UNKNOWN
            installedVersion == null -> AppStatus.NOT_INSTALLED
            hasUpdate -> AppStatus.UPDATE_AVAILABLE
            else -> AppStatus.UP_TO_DATE
        }

    /**
     * A newer build than the installed one exists, including while it is being installed,
     * so an updating app keeps its place at the top of the list and in the banner.
     */
    val hasUpdate: Boolean
        get() = app.androidBuild?.packageName != null && manifest != null && installedVersion != null &&
            isNewer(manifest, installedVersion)

    /**
     * By Android's version numbers where both are known: that is what Android itself goes by,
     * and other makers' version names need not follow the three-part form SemVer reads.
     */
    private fun isNewer(manifest: BuildManifest, installedVersion: String): Boolean =
        if (manifest.versionCode != null && installedCode != null) manifest.versionCode > installedCode
        else SemVer.isNewer(manifest.version, installedVersion)

    /** What to download and install for this app, or null when the catalogue has no usable build. */
    fun installRequest(): InstallRequest? {
        val packageName = app.androidBuild?.packageName ?: return null
        val manifest = manifest ?: return null
        val apkUrl = manifest.apkUrl?.takeIf { it.isNotBlank() } ?: return null
        return InstallRequest(app.slug, app.name, packageName, manifest.version, apkUrl, manifest.sizeBytes)
    }
}

/**
 * What the button and status line should say. UNKNOWN (no manifest yet) for an app that is
 * installed still opens it, so it is shown as up to date rather than as "Soon".
 */
fun AppRowState.displayStatus(): AppStatus =
    if (status == AppStatus.UNKNOWN && installedVersion != null) AppStatus.UP_TO_DATE else status
