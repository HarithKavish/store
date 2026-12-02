package com.harithkavish.store.update

import android.content.pm.PackageInstaller
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallPlanTest {

    private fun request(slug: String, pkg: String = "com.example.$slug") =
        InstallRequest(slug, slug, pkg, "1.0.0", "https://example.com/$slug.apk", 1000)

    @Test
    fun `store installs itself last, after every other app`() {
        val self = "com.harithkavish.store"
        val ordered = InstallPlan.order(
            listOf(request("store", self), request("music"), request("gallery")),
            self
        )
        assertEquals(listOf("music", "gallery", "store"), ordered.map { it.slug })
    }

    @Test
    fun `one install per package, in catalogue order`() {
        val ordered = InstallPlan.order(listOf(request("a"), request("b"), request("a")), "com.harithkavish.store")
        assertEquals(listOf("a", "b"), ordered.map { it.slug })
    }

    @Test
    fun `final statuses map to what the screen says`() {
        assertEquals(SessionResult.Installed, SessionResult.from(PackageInstaller.STATUS_SUCCESS, null))
        assertEquals(SessionResult.Cancelled, SessionResult.from(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        assertEquals(
            SessionResult.Failed("conflicts with the installed copy"),
            SessionResult.from(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        )
        assertEquals(SessionResult.Failed("not enough storage"), SessionResult.from(PackageInstaller.STATUS_FAILURE_STORAGE, null))
        assertEquals(SessionResult.Failed("odd failure"), SessionResult.from(PackageInstaller.STATUS_FAILURE, "odd failure"))
        assertEquals(SessionResult.Failed("install failed"), SessionResult.from(PackageInstaller.STATUS_FAILURE, " "))
    }

    @Test
    fun `download percent is bounded and unknown without a length`() {
        assertEquals(42, InstallState.Downloading(420, 1000).percent)
        assertEquals(100, InstallState.Downloading(1200, 1000).percent)
        assertNull(InstallState.Downloading(500, -1).percent)
    }

    @Test
    fun `copy streams every byte and reports progress at most every interval, plus the end`() {
        val data = ByteArray(ApkInstaller.BUFFER_BYTES * 5 + 123) { it.toByte() }
        val out = ByteArrayOutputStream()
        val reports = mutableListOf<Long>()
        // Each read advances the clock by half an interval, so progress is due every other chunk.
        var now = 0L
        val written = ApkInstaller.copy(
            ByteArrayInputStream(data), out, data.size.toLong(),
            onProgress = { bytes, _ -> reports += bytes },
            clock = { now.also { now += ApkInstaller.PROGRESS_INTERVAL_MS / 2 } }
        )
        assertEquals(data.size.toLong(), written)
        assertArrayEquals(data, out.toByteArray())
        assertEquals(0L, reports.first())
        assertEquals(data.size.toLong(), reports.last())
        // 6 chunks: a report every second chunk (3), plus the start and the end.
        assertTrue("reports: $reports", reports.size in 4..6)
        assertEquals(reports, reports.sorted())
    }
}
