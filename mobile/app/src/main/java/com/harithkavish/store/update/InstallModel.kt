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
        val fraction: Float? get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else null
        val percent: Int? get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else null
    }

    /** Handed to Android, which is verifying and installing it. */
    data object Installing : InstallState

    /**
     * Play Protect stopped a silent update; Store is about to go through with it a second
     * time. The user can still call it off.
     */
    data object Finishing : InstallState

    /**
     * Android wants the user to confirm, in its own dialog; [intent] opens it. [beforeDownload]
     * is true when it is asking up front, false when the app is already downloaded.
     */
    data class NeedsConfirmation(val sessionId: Int, val intent: Intent, val beforeDownload: Boolean = false) : InstallState
}

/** How a session ended, from PackageInstaller's final status. */
sealed interface SessionResult {
    data object Installed : SessionResult
    /** The user said no in Android's dialog. */
    data object Cancelled : SessionResult
    /**
     * Android ended it as if the user had said no, but its dialog was never opened, so nobody
     * was asked. See [Installs.tellApart].
     */
    data object Unasked : SessionResult
    /** Play Protect's check did not pass, or did not finish. */
    data object Blocked : SessionResult
    /** No final status arrived in time; the installed version is re-read instead. */
    data object Unknown : SessionResult
    data class Failed(val reason: String) : SessionResult

    companion object {
        fun from(status: Int, message: String?): SessionResult = when (status) {
            PackageInstaller.STATUS_SUCCESS -> Installed
            // One status for two things: the user's no, and a failed check by Play Protect
            // (PackageManager.installStatusToPublicStatus). Only the message tells them apart.
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                if (message != null && "INSTALL_FAILED_VERIFICATION" in message) Blocked else Cancelled
            PackageInstaller.STATUS_FAILURE_STORAGE -> Failed("not enough storage")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Failed("not compatible with this phone")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> Failed("conflicts with the installed copy")
            PackageInstaller.STATUS_FAILURE_INVALID -> Failed("the download was not a valid APK")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> Failed("blocked by the system")
            else -> Failed(message?.takeIf { it.isNotBlank() } ?: "install failed")
        }
    }
}

/** What came of asking the user before the download. */
enum class Approval {
    /** They said yes: the finished download installs with no further question. */
    GRANTED,
    /** They said no: nothing is downloaded. */
    DECLINED,
    /** This phone cannot ask up front: download first, and Android asks at the end. */
    UNAVAILABLE;

    companion object {
        fun from(status: Int): Approval = when (status) {
            PackageInstaller.STATUS_SUCCESS -> GRANTED
            PackageInstaller.STATUS_FAILURE_ABORTED -> DECLINED
            else -> UNAVAILABLE
        }
    }
}

/** A finished install, for the screen: refresh on success, say why on failure. */
data class InstallOutcome(val slug: String, val name: String, val result: SessionResult)

/** "2 of 3 done" for the Update all banner. */
data class BatchProgress(val done: Int, val total: Int)

/** A confirmation dialog Android asked for and the screen has not shown yet. */
data class PendingConfirmation(
    val slug: String,
    val sessionId: Int,
    val intent: Intent,
    val beforeDownload: Boolean = false
)

object InstallPlan {
    /**
     * Whether to ask the user before downloading. Only from Android 14, which added the way to
     * do it, and only when Android would ask at all: asking up front always shows a dialog,
     * even for an update that would otherwise have gone through silently.
     */
    fun asksUpFront(sdk: Int, installsSilently: Boolean): Boolean = sdk >= 34 && !installsSilently

    /**
     * Whether Android will update the installed copy without asking: Store put it there (or it
     * is Store itself) and it targets a recent enough Android. That floor rises with each
     * version and has stayed within two of it (Android 16 wants 34, Android 17 wants 35).
     * Too strict a guess only means one dialog more; it is never two.
     */
    fun installsSilently(sdk: Int, installedByStore: Boolean, targetSdk: Int): Boolean =
        sdk >= 31 && installedByStore && targetSdk >= sdk - 2

    /**
     * Android lets one installer update an app silently only once in 30 seconds
     * (SilentUpdatePolicy); sooner than that it shows its own dialog. A little over, since the
     * count starts slightly after the commit.
     */
    const val SILENT_GAP_MS = 35_000L

    /** How long to hold back the second silent update of an app after the first. */
    fun waitForSilent(firstCommitAt: Long, now: Long, gap: Long = SILENT_GAP_MS): Long =
        (firstCommitAt + gap - now).coerceIn(0, gap)

    /** Android refused the APK because its name is not the one the user approved. */
    fun isApprovalMismatch(result: SessionResult): Boolean =
        result is SessionResult.Failed && "inconsistent with" in result.reason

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
