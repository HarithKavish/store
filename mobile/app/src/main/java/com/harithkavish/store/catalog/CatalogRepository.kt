package com.harithkavish.store.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the ecosystem catalogue and per-app build manifests.
 *
 * Mirrors the ordered-fallback pattern Jarvis's own updater uses
 * (my_chatgpt/mobile/App.tsx, UPDATE_METADATA_URLS): try the live site first,
 * fall back to the raw GitHub copy of the same repo if Pages is unreachable.
 */
class CatalogRepository {

    private val catalogUrls = listOf(
        "https://store.harithkavish.com/catalog.json",
        "https://raw.githubusercontent.com/HarithKavish/store/main/catalog.json"
    )

    /** [manifestUrl] is the value of a build's `manifest` field, already an absolute or store-relative path. */
    private fun manifestUrls(manifestUrl: String): List<String> = listOf(
        "https://store.harithkavish.com/$manifestUrl",
        "https://raw.githubusercontent.com/HarithKavish/store/main/$manifestUrl"
    )

    suspend fun fetchCatalog(): Catalog = withContext(Dispatchers.IO) {
        val body = fetchFirstReachable(catalogUrls) ?: throw CatalogUnreachableException()
        parseCatalog(JSONObject(body))
    }

    suspend fun fetchManifest(manifestUrl: String): BuildManifest? = withContext(Dispatchers.IO) {
        val body = fetchFirstReachable(manifestUrls(manifestUrl)) ?: return@withContext null
        runCatching { parseManifest(JSONObject(body)) }.getOrNull()
    }

    private fun fetchFirstReachable(urls: List<String>): String? {
        for (url in urls) {
            runCatching { httpGet(url) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun httpGet(url: String): String {
        val connection = URL("$url?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.requestMethod = "GET"
        try {
            if (connection.responseCode !in 200..299) {
                throw java.io.IOException("HTTP ${connection.responseCode} for $url")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseCatalog(json: JSONObject): Catalog {
        val storeName = json.optJSONObject("store")?.optString("name") ?: "Store"
        val appsJson = json.optJSONArray("apps") ?: return Catalog(storeName, emptyList())
        val apps = (0 until appsJson.length()).mapNotNull { i ->
            runCatching { parseApp(appsJson.getJSONObject(i)) }.getOrNull()
        }
        return Catalog(storeName, apps)
    }

    private fun parseApp(json: JSONObject): CatalogApp {
        val builds = json.optJSONArray("builds")
        val androidBuildJson = (0 until (builds?.length() ?: 0))
            .map { builds!!.getJSONObject(it) }
            .firstOrNull { it.optString("platform").equals("Android", ignoreCase = true) }

        return CatalogApp(
            slug = json.getString("slug"),
            name = json.optString("name", json.getString("slug")),
            tagline = json.optString("tagline", ""),
            category = json.optString("category", ""),
            iconUrl = nullableString(json, "icon")?.let { "https://store.harithkavish.com/$it" },
            accent = nullableString(json, "accent")?.let(::parseColor),
            description = nullableString(json, "description").orEmpty(),
            features = objects(json, "features").map {
                AppFeature(nullableString(it, "title").orEmpty(), nullableString(it, "detail").orEmpty())
            }.filter { it.title.isNotBlank() },
            links = objects(json, "links").mapNotNull {
                val href = nullableString(it, "href")?.takeIf { url -> url.startsWith("https://") } ?: return@mapNotNull null
                AppLink(nullableString(it, "label") ?: href, href)
            },
            androidBuild = androidBuildJson?.let {
                AndroidBuild(
                    packageName = nullableString(it, "package_name"),
                    manifestUrl = nullableString(it, "manifest"),
                    directUrl = nullableString(it, "url"),
                    requirements = nullableString(it, "requirements")
                )
            }
        )
    }

    private fun objects(json: JSONObject, name: String): List<JSONObject> {
        val array = json.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun parseManifest(json: JSONObject): BuildManifest = BuildManifest(
        version = json.getString("version"),
        // optString("url") would return "" (not null) when the key is absent --
        // nullableString keeps a genuinely missing URL as null instead of an
        // empty string that would reach Uri.parse("") downstream.
        apkUrl = nullableString(json, "apk_url") ?: nullableString(json, "url"),
        sizeBytes = json.optLong("size_bytes", 0L),
        releaseNotes = nullableString(json, "release_notes")?.let(::readableNotes)
    )

    /**
     * org.json's own optString(name, null) treats an explicit JSON null the same
     * as "present" and stringifies it to the literal text "null" rather than
     * returning the fallback -- this is the correct null-safe read instead.
     */
    private fun nullableString(json: JSONObject, name: String): String? =
        if (json.has(name) && !json.isNull(name)) json.getString(name) else null

    companion object {
        /** "#RRGGBB" to an opaque colour; null for anything else. */
        internal fun parseColor(value: String): Int? =
            value.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or (0xFF shl 24) }

        /**
         * Release notes worth showing, or null. When an app is released without notes, its
         * manifest carries the release commit's subject instead ("release: Music v1.0.0 (#31)"),
         * which tells the reader nothing.
         */
        internal fun readableNotes(notes: String): String? =
            notes.trim().takeIf { it.isNotEmpty() && !it.startsWith("release:", ignoreCase = true) }
    }

    class CatalogUnreachableException : Exception("Could not reach the store catalogue")
}
