package com.harithkavish.store.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.View
import com.harithkavish.store.games.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A view that shows one picture. */
interface BitmapSlot {
    fun setBitmap(next: Bitmap?, fadeIn: Boolean)
}

/**
 * Loads catalogue icons and the profile picture, keeping them in memory so scrolling and every re-render (a filter, a
 * search keystroke, a download finishing) does not fetch them again. [AppIconView] rounds them.
 */
class IconLoader(private val scope: CoroutineScope) {

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun <V> load(view: V, url: String?, previous: Job?): Job? where V : View, V : BitmapSlot {
        previous?.cancel()
        val cached = url?.let { cache.get(it) }
        view.tag = url
        view.setBitmap(cached, fadeIn = false)
        if (url == null || cached != null) return null
        val context = view.context.applicationContext
        return scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { Http.open(context, url).inputStream.use { BitmapFactory.decodeStream(it) } }.getOrNull()
            } ?: return@launch
            cache.put(url, bitmap)
            // The view may have been rebound to another app while this loaded.
            if (view.tag == url) view.setBitmap(bitmap, fadeIn = true)
        }
    }
}
