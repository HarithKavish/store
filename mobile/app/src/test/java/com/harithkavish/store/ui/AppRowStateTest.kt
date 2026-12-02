package com.harithkavish.store.ui

import com.harithkavish.store.catalog.AndroidBuild
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.update.InstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRowStateTest {

    private val app = CatalogApp(
        slug = "mylife", name = "My Life", tagline = "", category = "Health", iconUrl = null, featured = false,
        androidBuild = AndroidBuild("com.harithkavish.mylife", "https://example.com/latest.json", null)
    )
    private val manifest = BuildManifest("0.1.1", "https://example.com/mylife-v0.1.1.apk", 3_516_519, null)

    @Test
    fun `an update keeps its place while it installs`() {
        val row = AppRowState(app, manifest, installedVersion = "0.1.0")
        assertEquals(AppStatus.UPDATE_AVAILABLE, row.status)
        val installing = row.copy(install = InstallState.Downloading(1_000_000, 3_516_519))
        assertEquals(AppStatus.IN_PROGRESS, installing.status)
        assertTrue(installing.hasUpdate)
    }

    @Test
    fun `no update once the new version is installed, or when nothing is installed`() {
        assertFalse(AppRowState(app, manifest, installedVersion = "0.1.1").hasUpdate)
        assertFalse(AppRowState(app, manifest, installedVersion = null).hasUpdate)
        assertEquals(AppStatus.NOT_INSTALLED, AppRowState(app, manifest, installedVersion = null).status)
    }

    @Test
    fun `install request carries what the installer needs`() {
        val request = AppRowState(app, manifest, installedVersion = "0.1.0").installRequest()!!
        assertEquals("mylife", request.slug)
        assertEquals("com.harithkavish.mylife", request.packageName)
        assertEquals("https://example.com/mylife-v0.1.1.apk", request.apkUrl)
        assertEquals(3_516_519L, request.sizeBytes)
    }

    @Test
    fun `no install request without a package name or a download link`() {
        assertNull(AppRowState(app, manifest.copy(apkUrl = " "), installedVersion = null).installRequest())
        assertNull(AppRowState(app.copy(androidBuild = AndroidBuild(null, null, null)), manifest, null).installRequest())
        assertNull(AppRowState(app, null, null).installRequest())
    }
}
