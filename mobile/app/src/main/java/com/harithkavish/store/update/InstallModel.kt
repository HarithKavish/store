package com.harithkavish.store.update

import android.content.Intent
import android.content.pm.PackageInstaller

/** One app to download and install: what the catalogue and its latest.json say. */
data class InstallRequest(
    val slug: String,
    val name: String,
    val packageName: String,
    val version: String,
    val apkUrl: String,
    /** From latest.json; used for progress only when the server sends no length. */
    val sizeBytes: Long
)

/** Where one app's install has got to. An app with nothing happening has no state at all. */
sealed interface InstallState {
    /** Waiting for a download slot, or (Store itself) for every other install to finish first. */
    data object Queued : InstallState

    /** Bytes streamed into the install session so far; [total] is -1 when unknown. */
    data class Downloading(val bytes: Long, val total: Long) : InstallState {
        val percent: Int? get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else null
    }

    /** Handed to Android, which is verifying and installing it. */
    data object Installing : InstallState

    /** Android wants the user to confirm, in its own dialog; [intent] opens it. */
    data class NeedsConfirmation(val sessionId: Int, val intent: Intent) : InstallState
}

/** How a session ended, from PackageInstaller's final status. */
sealed interface SessionResult {
    data object Installed : SessionResult
    /** The user said no in Android's dialog. */
    data object Cancelled : SessionResult
    /** No final status arrived in time; the installed version is re-read instead. */
    data object Unknown : SessionResult
    data class Failed(val reason: String) : SessionResult

    companion object {
        fun from(status: Int, message: String?): SessionResult = when (status) {
            PackageInstaller.STATUS_SUCCESS -> Installed
            PackageInstaller.STATUS_FAILURE_ABORTED -> Cancelled
            PackageInstaller.STATUS_FAILURE_STORAGE -> Failed("not enough storage")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Failed("not compatible with this phone")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> Failed("conflicts with the installed copy")
            PackageInstaller.STATUS_FAILURE_INVALID -> Failed("the download was not a valid APK")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> Failed("blocked by the system")
            else -> Failed(message?.takeIf { it.isNotBlank() } ?: "install failed")
        }
    }
}

/** A finished install, for the screen: refresh on success, say why on failure. */
data class InstallOutcome(val slug: String, val name: String, val result: SessionResult)

/** "2 of 3 done" for the Update all banner. */
data class BatchProgress(val done: Int, val total: Int)

/** A confirmation dialog Android asked for and the screen has not shown yet. */
data class PendingConfirmation(val slug: String, val sessionId: Int, val intent: Intent)

object InstallPlan {
    /**
     * The order installs start in: one per package, catalogue order, and Store itself last.
     * Installing Store replaces the running app and ends its process, which would cut short
     * any download still going.
     */
    fun order(requests: List<InstallRequest>, selfPackage: String): List<InstallRequest> {
        val unique = requests.distinctBy { it.packageName }
        return unique.filter { it.packageName != selfPackage } + unique.filter { it.packageName == selfPackage }
    }
}
