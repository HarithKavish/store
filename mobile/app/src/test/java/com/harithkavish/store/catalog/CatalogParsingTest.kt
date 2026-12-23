package com.harithkavish.store.catalog

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CatalogParsingTest {

    @Test
    fun `the real catalogue has what an open card shows`() {
        val json = JSONObject(File("../../catalog.json").readText())
        val catalog = CatalogRepository().parseCatalog(json)
        assertEquals(json.getJSONArray("apps").length(), catalog.apps.size)
        for (app in catalog.apps) {
            assertTrue("${app.slug} description", app.description.isNotBlank())
            assertTrue("${app.slug} accent", app.accent != null)
        }
    }

    @Test
    fun `an app with only a slug still parses, and only https links are kept`() {
        val app = CatalogRepository().parseCatalog(JSONObject(
            """{"apps":[{"slug":"a","accent":"blue","links":[{"label":"x","href":"javascript:1"},{"href":"https://e.com"}]}]}"""
        )).apps.single()
        assertNull(app.accent)
        assertEquals(listOf(AppLink("https://e.com", "https://e.com")), app.links)
    }

    @Test
    fun `a release commit's subject is not release notes`() {
        assertNull(CatalogRepository.readableNotes("release: Music v1.0.0 (#31)"))
        assertNull(CatalogRepository.readableNotes("  "))
        assertEquals("Faster installs.", CatalogRepository.readableNotes("Faster installs.\n"))
    }

    @Test
    fun `colours are opaque or absent`() {
        assertEquals(0xFF3AA8FF.toInt(), CatalogRepository.parseColor("#3aa8ff"))
        assertNull(CatalogRepository.parseColor("#fff"))
    }
}
