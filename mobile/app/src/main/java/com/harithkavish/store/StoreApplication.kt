package com.harithkavish.store

import android.app.Application
import com.harithkavish.store.update.ApkInstaller
import java.io.File

class StoreApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // A download cut short by the process dying leaves an uncommitted session behind.
        ApkInstaller(this).abandonStaleSessions()
        removeLegacyDownloads()
    }

    /**
     * Store 0.0.2 and earlier downloaded APKs into files/updates with DownloadManager and
     * tracked them in a preferences file. Nothing reads either any more.
     */
    private fun removeLegacyDownloads() {
        runCatching {
            getExternalFilesDir(null)?.let { File(it, "updates") }?.takeIf { it.exists() }?.deleteRecursively()
            deleteSharedPreferences("update_manager_pending")
        }
    }
}
