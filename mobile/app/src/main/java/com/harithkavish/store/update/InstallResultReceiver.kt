package com.harithkavish.store.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * PackageInstaller's status callback for a committed session. It reaches this receiver
 * through Store's own PendingIntent, so the receiver can stay unexported. (The old
 * DownloadManager receiver could not: its broadcast came from the system's download app,
 * and an unexported receiver never got it, so rows sat on "Downloading" until the app was
 * reopened.)
 */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val slug = intent.getStringExtra(EXTRA_SLUG) ?: return
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val beforeDownload = intent.action == ACTION_APPROVAL
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = confirmationIntent(intent)
            if (confirm != null) {
                Installs.onNeedsConfirmation(slug, sessionId, confirm, beforeDownload)
                return
            }
        }
        if (beforeDownload) {
            Installs.onApproval(sessionId, Approval.from(status))
            return
        }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val result = Installs.tellApart(sessionId, SessionResult.from(status, message))
        InstallNotes.keep(context, slug, InstallNotes.wordsFor(result, message))
        Installs.onFinished(slug, sessionId, result)
    }

    private fun confirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

    companion object {
        /** The answer to a question asked before the download, not the end of an install. */
        const val ACTION_APPROVAL = "com.harithkavish.store.action.APPROVAL"
        const val EXTRA_SLUG = "com.harithkavish.store.extra.SLUG"
    }
}
