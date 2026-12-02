package app.inkask.tablet

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

internal data class PdfPageFrame(val size: PageSize?, val bitmap: Bitmap?, val failed: Boolean)

internal class PdfPageImages(private val pdf: NativePdf) {
    private data class Key(val page: Int, val rotation: Int)
    private data class Detail(val size: PageSize, val bitmap: Bitmap, val requestedWidth: Int)

    val pageCount get() = pdf.pageCount
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val previews = object : LruCache<Key, PdfPreview>(10 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: PdfPreview) = value.bitmap.allocationByteCount
    }
    private val visibleDetails = mutableMapOf<Key, Detail>()
    private val offscreenDetails = object : LruCache<Key, Detail>(32 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Detail) = value.bitmap.allocationByteCount
    }
    private val failures = LruCache<Key, Boolean>(32)
    private val updates = mutableIntStateOf(0)

    fun keepVisibleDetails(visible: IntRange, rotation: Int) {
        // Promote before evicting anything so pages entering view keep their detail.
        for (page in visible) {
            val key = Key(page, rotation)
            offscreenDetails.remove(key)?.let { visibleDetails[key] = it }
        }
        val entries = visibleDetails.iterator()
        while (entries.hasNext()) {
            val (key, detail) = entries.next()
            if (key.rotation != rotation || key.page !in visible) {
                entries.remove()
                offscreenDetails.put(key, detail)
            }
        }
        trimOffscreenDetails()
    }

    private fun detail(key: Key): Detail? = visibleDetails[key] ?: offscreenDetails.get(key)

    private fun trimOffscreenDetails() {
        val visibleBytes = visibleDetails.values.sumOf { it.bitmap.allocationByteCount }
        offscreenDetails.trimToSize((offscreenDetails.maxSize() - visibleBytes).coerceAtLeast(0))
    }

    fun frame(page: Int, rotation: Int): PdfPageFrame {
        updates.intValue
        val key = Key(page, rotation)
        val detail = detail(key)
        val preview = previews.get(key)
        return PdfPageFrame(detail?.size ?: preview?.size, detail?.bitmap ?: preview?.bitmap, failures.get(key) == true)
    }

    suspend fun preparePreview(page: Int, rotation: Int) {
        val key = Key(page, rotation)
        if (previews.get(key) != null || detail(key) != null || failures.get(key) == true) return
        try {
            withContext(worker) {
                try {
                    previews.put(key, pdf.preview(page, rotation))
                } catch (_: RuntimeException) {
                    failures.put(key, true)
                }
            }
        } finally {
            // A canceled scroll window may still have completed the native render.
            if (previews.get(key) != null || failures.get(key) == true) updates.intValue++
        }
    }

    suspend fun prepareDetail(page: Int, rotation: Int, width: Int) {
        val key = Key(page, rotation)
        val preview = previews.get(key)
        val existing = detail(key)
        val size = existing?.size ?: preview?.size ?: return
        if ((existing?.requestedWidth ?: 0) >= width || (preview?.bitmap?.width ?: 0) >= width) return
        val bitmap = withContext(worker) {
            try { pdf.render(page, width, rotation) } catch (_: RuntimeException) { null }
        } ?: return
        // Visible pages can exceed the cache budget at some zoom levels. Keep them
        // until they leave the screen, and use the remaining budget for past pages.
        visibleDetails[key] = Detail(size, bitmap, width)
        trimOffscreenDetails()
        updates.intValue++
    }
}

internal fun nearbyPreviewPages(visible: IntRange, pageCount: Int, forward: Boolean): List<Int> = buildList {
    for (distance in 1..6) {
        val ahead = if (forward) visible.last + distance else visible.first - distance
        val behind = if (forward) visible.first - distance else visible.last + distance
        if (ahead in 1..pageCount) add(ahead)
        if (distance <= 2 && behind in 1..pageCount) add(behind)
    }
}

private data class PdfRenderWindow(val visible: IntRange, val moving: Boolean, val detailWidth: Int)

@Composable
internal fun LoadPdfPageImages(images: PdfPageImages, scroll: LazyListState, rotation: Int, width: Int) {
    val renderWidth by rememberUpdatedState(((width.coerceAtLeast(1) + 95) / 96) * 96)
    LaunchedEffect(images, scroll, rotation) {
        var previousFirst = scroll.firstVisibleItemIndex + 1
        var forward = true
        snapshotFlow {
            val items = scroll.layoutInfo.visibleItemsInfo
            val first = (items.firstOrNull()?.index ?: scroll.firstVisibleItemIndex) + 1
            val last = items.lastOrNull()?.index?.plus(1) ?: first
            val moving = scroll.isScrollInProgress
            PdfRenderWindow(first..last, moving, if (moving) 0 else renderWidth)
        }.collectLatest { window ->
            val visible = window.visible
            images.keepVisibleDetails(visible, rotation)
            if (visible.first != previousFirst) forward = visible.first > previousFirst
            previousFirst = visible.first
            val nearby = nearbyPreviewPages(visible, images.pageCount, forward)
            for (page in visible) images.preparePreview(page, rotation)
            for (page in nearby.take(3)) images.preparePreview(page, rotation)
            if (!window.moving) {
                delay(105)
                for (page in visible) images.prepareDetail(page, rotation, window.detailWidth)
            }
            for (page in nearby.drop(3)) images.preparePreview(page, rotation)
        }
    }
}
