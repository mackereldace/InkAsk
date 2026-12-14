package app.inkask.tablet

import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun Char.brokenGlyph() = this == '\uFFFD' || this in '\uE000'..'\uF8FF' ||
    (isISOControl() && !isWhitespace())

private fun String.usableLetters() = count { it.isLetterOrDigit() && !it.brokenGlyph() }

internal fun JSONObject?.needsLocalOcr(): Boolean {
    if (this == null) return true
    if (optBoolean("preferNativeText") || currentPdfAnalysis() != null) return false
    if (optString("source") == "ocr" && optString("status") == "ready") return false
    val text = optString("text").filterNot(Char::isWhitespace)
    if (text.isEmpty() || optString("status") != "ready") return true
    // A scan can have a real page number or a few extracted glyphs over the page image.
    return text.count(Char::isLetter) < 5 || text.count { it.brokenGlyph() } * 6 >= text.length
}

internal fun JSONObject.acceptsAutomaticScan(scan: JSONObject): Boolean {
    if (!needsLocalOcr() || scan.optString("status") != "ready") return false
    val candidate = scan.optString("text")
    if (candidate.none(Char::isLetter)) return false
    val original = optString("text")
    return candidate.usableLetters() > original.usableLetters() ||
        (original.any { it.brokenGlyph() } && candidate.usableLetters() >= original.usableLetters() * .8)
}

internal data class PdfScanResult(val project: JSONObject, val updated: Boolean)

internal class PdfTextRecognition {
    // Serialize bitmap allocation and recheck the saved layer after waiting for another pane.
    private val lock = Mutex()
    private val emptyPages = linkedSetOf<Pair<String, Int>>()

    suspend fun recognize(workspace: Workspace, doc: Opened, page: Int, force: Boolean): PdfScanResult =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val id = doc.item.id
                val key = id to page
                val before = workspace.project(id)
                val record = before.pageRecord(page)
                if (record?.has("ocrOriginal") == true) return@withLock PdfScanResult(before, false)
                val original = record?.takeUnless { it.needsNativePdfIndex() }
                    ?: if (doc.pdf.canSelectText) runCatching { doc.pdf.index(page) }.getOrNull() else null
                if (!force && (key in emptyPages || !record.needsLocalOcr() || !original.needsLocalOcr())) {
                    return@withLock PdfScanResult(before, false)
                }
                coroutineContext.ensureActive()
                // ML Kit cannot cancel a submitted image. Hold the lock until the pixels
                // have been released, even when the reader scrolls to another page.
                val scan = withContext(NonCancellable) { scanPage(doc.pdf, page) }
                coroutineContext.ensureActive()
                if (scan.optString("status") != "ready" || scan.optString("text").isBlank() ||
                    (!force && !(original ?: JSONObject()).acceptsAutomaticScan(scan))) {
                    if (!force) {
                        emptyPages.add(key)
                        if (emptyPages.size > 256) emptyPages.remove(emptyPages.first())
                    }
                    return@withLock PdfScanResult(before, false)
                }
                var applied = false
                val project = workspace.update(id) { current ->
                    val latest = current.pageRecord(page)
                    if (latest?.has("ocrOriginal") != true && (force || (latest ?: JSONObject()).acceptsAutomaticScan(scan))) {
                        current.useScannedPage(scan, original)
                        applied = true
                    }
                }
                if (applied) emptyPages.remove(key)
                PdfScanResult(project, applied)
            }
        }
}

internal fun JSONObject.pageRecord(page: Int): JSONObject? =
    optJSONArray("pages").objects().firstOrNull { it.optInt("page") == page }

private suspend fun scanPage(pdf: NativePdf, page: Int): JSONObject {
    val pageSize = pdf.size(page)
    val bitmap = pdf.render(page, 2300, 0)
    val scaleX = pageSize.width.toFloat() / bitmap.width
    val scaleY = pageSize.height.toFloat() / bitmap.height
    val recognizer = try {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    } catch (error: Exception) {
        bitmap.recycle()
        throw error
    }
    val result = suspendCancellableCoroutine { continuation ->
        // The task owns the pixels until its completion callback.
        val task = try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
        } catch (error: Exception) {
            recognizer.close()
            bitmap.recycle()
            continuation.resumeWithException(error)
            return@suspendCancellableCoroutine
        }
        task.addOnCompleteListener { completed ->
            recognizer.close()
            bitmap.recycle()
            if (continuation.isActive) {
                if (completed.isSuccessful) continuation.resume(completed.result)
                else continuation.resumeWithException(IllegalStateException("本页识别失败。", completed.exception))
            }
        }
    }
    val words = JSONArray()
    val lines = result.textBlocks.flatMap { it.lines }.filter { it.text.isNotBlank() }
    for ((index, line) in lines.withIndex()) {
        fun record(text: String, box: Rect?) {
            if (text.isBlank() || box == null || box.isEmpty) return
            words.put(JSONObject().put("text", text).put("line", index).put("rect", JSONArray(listOf(
                box.left * scaleX, pageSize.height - box.bottom * scaleY,
                box.right * scaleX, pageSize.height - box.top * scaleY,
            ))))
        }
        val start = words.length()
        for (word in line.elements) {
            val symbols = word.symbols
            if (word.text.any { it in '\u3400'..'\u9fff' } && symbols.size > 1 &&
                symbols.all { it.boundingBox?.isEmpty == false } && symbols.joinToString("") { it.text } == word.text) {
                for (symbol in symbols) record(symbol.text, symbol.boundingBox)
            } else record(word.text, word.boundingBox)
        }
        if (words.length() == start) record(line.text, line.boundingBox)
    }
    val text = lines.joinToString("\n") { it.text.trim() }.trim()
    return JSONObject().put("page", page).put("text", text).put("source", "ocr")
        .put("status", if (words.length() == 0 || text.isEmpty()) "empty" else "ready")
        .put("width", pageSize.width).put("height", pageSize.height).put("words", words)
}

internal fun ocrSelectionText(words: List<JSONObject>): String = buildString {
    var lastLine = -1
    for (word in words) {
        val text = word.optString("text").trim()
        if (text.isEmpty()) continue
        val line = word.optInt("line", -1)
        if (isNotEmpty()) {
            val left = last()
            val right = text.first()
            if (lastLine >= 0 && line >= 0 && lastLine != line) append('\n')
            else if (!(left.isDigit() && right.isDigit()) && left.isLetterOrDigit() && right.isLetterOrDigit() &&
                left !in '\u3400'..'\u9fff' && right !in '\u3400'..'\u9fff') append(' ')
        }
        append(text)
        lastLine = line
    }
}

// Resolve character offsets against the text that will also be indexed.
// A recognizer may split "2.4.15" into six adjacent boxes, and a corrected
// word may span inserted spaces. Neither case is a reason to invent separators.
internal fun ocrSelectionText(text: String, words: List<JSONObject>, order: IntRange): String {
    fun fallback() = ocrSelectionText(words.subList(order.first, order.last + 1))
    var offset = 0
    var begin = -1
    for (index in 0..order.last) {
        for (character in words[index].optString("text")) {
            if (character.isWhitespace()) continue
            while (offset < text.length && text[offset].isWhitespace()) offset++
            if (text.getOrNull(offset) != character) return fallback()
            if (index >= order.first && begin < 0) begin = offset
            offset++
        }
    }
    return if (begin < 0) fallback() else text.substring(begin, offset)
}

internal fun JSONObject.ocrRange(start: Point?, end: Point?): PdfRange? {
    val height = getInt("height")
    val words = optJSONArray("words").objects()
    if (words.isEmpty()) return null
    val bounds = words.map {
        val box = it.getJSONArray("rect")
        RectF(box.getDouble(0).toFloat(), height - box.getDouble(3).toFloat(),
            box.getDouble(2).toFloat(), height - box.getDouble(1).toFloat())
    }
    fun nearest(point: Point): Int = bounds.indices.minBy { index ->
        val box = bounds[index]
        val x = point.x.coerceIn(box.left.toInt(), box.right.toInt())
        val y = point.y.coerceIn(box.top.toInt(), box.bottom.toInt())
        (point.x - x).toDouble() * (point.x - x) + (point.y - y).toDouble() * (point.y - y)
    }
    val first = start?.let(::nearest) ?: 0
    if (start != null && start == end && !bounds[first].contains(start.x.toFloat(), start.y.toFloat())) return null
    val last = end?.let(::nearest) ?: words.lastIndex
    val order = minOf(first, last)..maxOf(first, last)
    return PdfRange(getInt("page"), ocrSelectionText(optString("text"), words, order), order.map { bounds[it] })
}


internal fun JSONObject.useScannedPage(scan: JSONObject, original: JSONObject?) {
    if (scan.optString("status") != "ready" || scan.optString("text").isBlank()) return
    val page = scan.getInt("page")
    val records = getJSONArray("pages")
    val index = (0 until records.length()).firstOrNull { records.optJSONObject(it)?.optInt("page") == page }
    val previous = index?.let(records::getJSONObject)
    if (previous?.has("ocrOriginal") == true) return
    fun JSONObject?.nativeLayer() = this?.takeIf {
        it.optString("source") == "native" && it.optString("status") == "ready" && it.optString("text").isNotBlank()
    }
    val native = previous?.optJSONObject("nativeTextLayer").nativeLayer() ?: previous.nativeLayer() ?: original.nativeLayer()
    if (previous != null && previous.optString("text") == scan.optString("text")) {
        previous.currentPdfAnalysis()?.let { scan.put("analysis", it) }
    }
    native?.let { scan.put("nativeTextLayer", it) }
    records.put(index ?: records.length(), scan)
}

internal fun JSONObject.restoreNativePageText(page: Int) {
    val records = getJSONArray("pages")
    val index = (0 until records.length()).firstOrNull { records.optJSONObject(it)?.optInt("page") == page } ?: return
    val active = records.getJSONObject(index)
    check(!active.has("ocrOriginal")) { "请先在校对中恢复识别原稿。" }
    val native = active.optJSONObject("nativeTextLayer") ?: return
    if (native.optString("source") == "native") records.put(index, native.put("preferNativeText", true))
}
