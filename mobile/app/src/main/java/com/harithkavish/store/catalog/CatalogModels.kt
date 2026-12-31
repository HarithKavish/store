package com.harithkavish.store.catalog

/** Mirrors the shape of https://store.harithkavish.com/catalog.json — see store/README.md. */
data class Catalog(
    val storeName: String,
    val apps: List<CatalogApp>
)

data class CatalogApp(
    val slug: String,
    val name: String,
    val tagline: String,
    val category: String,
    val iconUrl: String?,
    /** The app's own colour as 0xAARRGGBB, or null when the catalogue gives none. */
    val accent: Int? = null,
    val description: String = "",
    val features: List<AppFeature> = emptyList(),
    val links: List<AppLink> = emptyList(),
    /** The Android build entry, if this app ships one. Apps without one (iOS-only, etc.) are hidden from Store. */
    val androidBuild: AndroidBuild?
)

data class AppFeature(val title: String, val detail: String)

data class AppLink(val label: String, val href: String)

data class AndroidBuild(
    val packageName: String?,
    val manifestUrl: String?,
    val directUrl: String?,
    val requirements: String? = null
)

/** One app's `latest.json` — see store/apps/<slug>/mobile/android/latest.json. */
data class BuildManifest(
    val version: String,
    /** Null when the manifest carries no usable download link. */
    val apkUrl: String?,
    val sizeBytes: Long,
    val releaseNotes: String?,
    /** Android's own version number, where the source gives it (the game archive does). */
    val versionCode: Long? = null
)
