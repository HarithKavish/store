package com.harithkavish.store.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.icu.util.ULocale
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Installs an APK the way app stores do: it is streamed from the network straight into a
 * PackageInstaller session, with no temporary file and no system DownloadManager, then the
 * session is committed.
 *
 * - On Android 12+ an update installs with no dialog at all when Store installed the copy
 *   being updated (or is updating itself) and the app targets a recent enough SDK
 *   (USER_ACTION_NOT_REQUIRED plus the UPDATE_PACKAGES_WITHOUT_USER_ACTION permission).
 * - Otherwise Android has to ask the user. On Android 14+ Store has it ask first
 *   ([requestApproval]), so one answer covers the download and the install. Older versions
 *   can only ask once the download is done.
 * - Either way Android answers STATUS_PENDING_USER_ACTION with its confirmation dialog;
 *   [InstallResultReceiver] and the screen take it from there.
 */
class ApkInstaller(context: Context) {

    private val context = context.applicationContext
    private val installer: PackageInstaller get() = context.packageManager.packageInstaller

    fun createSession(request: InstallRequest): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Android refuses the APK if it turns out to be some other package.
            setAppPackageName(request.packageName)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (request.sizeBytes > 0) setSize(request.sizeBytes)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
        }
        return installer.createSession(params)
    }

    /** Whether the user should be asked before [request] downloads; see [InstallPlan.asksUpFront]. */
    fun asksUpFront(request: InstallRequest): Boolean =
        InstallPlan.asksUpFront(Build.VERSION.SDK_INT, installsSilently(request.packageName))

    /** Whether Android will update the installed copy without a dialog of its own. */
    fun installsSilently(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val packages = context.packageManager
        return try {
            val byStore = packageName == context.packageName ||
                packages.getInstallSourceInfo(packageName).installingPackageName == context.packageName
            InstallPlan.installsSilently(
                Build.VERSION.SDK_INT, byStore, packages.getApplicationInfo(packageName, 0).targetSdkVersion
            )
        } catch (_: PackageManager.NameNotFoundException) {
            false // Not installed: Android always asks.
        }
    }

    /**
     * Has Android show its install dialog now, before anything is downloaded. The answer
     * comes back through [InstallResultReceiver]. Android later checks that the APK's name is
     * the one the user saw: the installed copy's name when there is one, else the catalogue's.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun requestApproval(sessionId: Int, request: InstallRequest) {
        val packages = context.packageManager
        val installedLabel = runCatching {
            packages.getApplicationLabel(packages.getApplicationInfo(request.packageName, 0))
        }.getOrNull()
        val details = PackageInstaller.PreapprovalDetails.Builder()
            .setPackageName(request.packageName)
            .setLabel(installedLabel ?: request.name)
            .setLocale(ULocale.ENGLISH)
            .build()
        installer.openSession(sessionId).use {
            it.requestUserPreapproval(details, statusReceiver(sessionId, request.slug, InstallResultReceiver.ACTION_APPROVAL))
        }
    }

    /**
     * Streams the APK into the session, reporting (bytes, total) at most every
     * [PROGRESS_INTERVAL_MS]. Throws IOException on an HTTP error or a short read.
     */
    fun download(sessionId: Int, request: InstallRequest, onProgress: (Long, Long) -> Unit) {
        val connection = (URL(request.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            // The length must be the APK's own, so no transparent compression.
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("download failed (HTTP $code)")
            val length = connection.contentLengthLong
            val total = if (length > 0) length else request.sizeBytes
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, if (length > 0) length else -1).use { out ->
                    val written = connection.inputStream.use { input -> copy(input, out, total, onProgress) }
                    if (length > 0 && written != length) {
                        throw IOException("download cut short ($written of $length bytes)")
                    }
                    session.fsync(out)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun commit(sessionId: Int, slug: String) {
        installer.openSession(sessionId).use { it.commit(statusReceiver(sessionId, slug)) }
    }

    fun abandon(sessionId: Int) {
        runCatching { installer.abandonSession(sessionId) }
    }

    /**
     * Abandons Store's sessions that were never committed: what is left when the process
     * died mid-download. Committed ones are kept, since they may be waiting on the user.
     */
    fun abandonStaleSessions() {
        // SessionInfo.isCommitted() exists from API 29 (Q): see the SDK's
        // platforms/android-34/data/api-versions.xml, "isCommitted()Z since 29". Below that a
        // committed session cannot be told from a stale one, so nothing is touched there.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            installer.mySessions.filter { !it.isCommitted }.forEach { abandon(it.sessionId) }
        }
    }

    fun canRequestInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun installPermissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    private fun statusReceiver(sessionId: Int, slug: String, action: String? = null): IntentSender {
        // The action also keeps the two PendingIntents of one session apart.
        val intent = Intent(context, InstallResultReceiver::class.java)
            .setAction(action)
            .putExtra(InstallResultReceiver.EXTRA_SLUG, slug)
        // Mutable: PackageInstaller adds the status extras to it.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender
    }

    companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val PROGRESS_INTERVAL_MS = 120L
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        /** Copies [input] to [out], reporting progress no more often than every [PROGRESS_INTERVAL_MS]. */
        fun copy(
            input: InputStream,
            out: OutputStream,
            total: Long,
            onProgress: (Long, Long) -> Unit,
            clock: () -> Long = SystemClock::elapsedRealtime
        ): Long {
            val buffer = ByteArray(BUFFER_BYTES)
            var written = 0L
            var lastReport = clock()
            onProgress(0, total)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                written += n
                val now = clock()
                if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                    onProgress(written, total)
                    lastReport = now
                }
            }
            onProgress(written, total)
            return written
        }
    }
}
