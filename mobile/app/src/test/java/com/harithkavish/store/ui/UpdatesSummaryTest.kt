package com.harithkavish.store.ui

import com.harithkavish.store.catalog.AndroidBuild
import com.harithkavish.store.catalog.BuildManifest
import com.harithkavish.store.catalog.CatalogApp
import com.harithkavish.store.update.InstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesSummaryTest {

    private fun row(slug: String, installed: String?, install: InstallState? = null) = AppRowState(
        CatalogApp(slug, slug, "", "", null, androidBuild = AndroidBuild("com.example.$slug", null, null)),
        BuildManifest("2.0.0", "https://example.com/$slug.apk", 1000, null), installed, install
    )

    @Test
    fun `one update needs no summary, two do`() {
        assertNull(UpdatesSummary.of(listOf(row("a", "1.0.0"), row("b", "2.0.0")), 0, 0))
        val two = UpdatesSummary.of(listOf(row("a", "1.0.0"), row("b", "1.0.0")), 0, 0)!!
        assertEquals(listOf("a", "b"), two.names)
        assertNull(two.fraction)
    }

    @Test
    fun `installing a single app shows no summary`() {
        assertNull(UpdatesSummary.of(listOf(row("a", null, InstallState.Downloading(1, 2))), 0, 1))
    }

    @Test
    fun `a running group counts finished apps whole and the rest by their download`() {
        val rows = listOf(row("a", "2.0.0"), row("b", "1.0.0", InstallState.Downloading(500, 1000)))
        val summary = UpdatesSummary.of(rows, done = 1, total = 2)!!
        assertEquals(listOf("b"), summary.names)
        assertEquals((1 + 0.45f) / 2, summary.fraction!!, 0.001f)
    }
}
