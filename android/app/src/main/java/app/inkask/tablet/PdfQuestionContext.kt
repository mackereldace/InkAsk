package app.inkask.tablet

import android.graphics.RectF
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

private const val ReadingIndexRadius = 3

internal fun priorityPdfPages(total: Int, anchors: List<Int>): List<Int> =
    anchors.flatMap { page ->
        ((page - ReadingIndexRadius).coerceAtLeast(1)..(page + ReadingIndexRadius).coerceAtMost(total))
            .sortedBy { abs(it - page) }
    }.distinct()

internal fun JSONObject.needsNativePdfIndex(): Boolean =
    optString("status") in setOf("pending", "error") || missingNativeTextBounds()

internal fun JSONObject.mergeNativePdfIndex(indexed: List<JSONObject>) {
    if (indexed.isEmpty()) return
    val records = getJSONArray("pages")
    val positions = records.objects().withIndex().associate { it.value.getInt("page") to it.index }
    for (page in indexed) {
        val position = positions[page.getInt("page")]
        if (position == null) {
            records.put(page)
            continue
        }
        val previous = records.getJSONObject(position)
        if (!previous.needsNativePdfIndex() ||
            (previous.missingNativeTextBounds() && (page.optString("status") != "ready" || page.missingNativeTextBounds()))) continue
        if (previous.optBoolean("preferNativeText")) page.put("preferNativeText", true)
        if (previous.optString("text") == page.optString("text")) {
            previous.currentPdfAnalysis()?.let { page.put("analysis", it) }
        }
        records.put(position, page)
    }
}

// For a backward reference, check the two preceding pages before spending the
// small per-question OCR allowance on the following pages.
internal fun nearbyStatementPages(total: Int, anchor: Int): List<Int> =
    listOf(-1, -2, 1, -3, 2, 3).map { anchor + it }.filter { it in 1..total }

// Mirror the branch snapshot used by the reading core. When a reader
// branches from an older answer, later questions in that note do not apply.
internal fun pdfReferenceHistory(note: JSONObject?, messageId: String?): List<String> {
    if (note == null) return emptyList()
    val messages = note.optJSONArray("messages").objects()
    val end = if (messageId == null) messages.size else messages.indexOfFirst { it.optString("id") == messageId }
    if (end < 0) return emptyList()
    return (note.optJSONArray("inheritedHistory").objects() + messages.take(end))
        .filter { it.optString("role") == "user" }
        .map { it.optString("content") }.filter { it.isNotBlank() }.takeLast(4)
}

internal suspend fun preparePdfQuestionIndex(
    doc: Opened, workspace: Workspace, question: String, selectedPages: List<Int>,
    parentNoteId: String?, readerPage: Int, autoOcr: Boolean, branchQuote: String?, parentMessageId: String?,
): List<JSONObject> {
    val pdf = doc.pdf
    val project = workspace.project(doc.item.id)
    val parent = parentNoteId?.let { id ->
        project.optJSONArray("notes").objects().firstOrNull { it.optString("id") == id }
    }
    val savedAnchor = parent?.optJSONObject("anchor")
    val anchors = selectedPages.ifEmpty {
        savedAnchor?.anchorParts().orEmpty().map { it.optInt("page") }
    }.filter { it in 1..pdf.pageCount }.ifEmpty { listOf(readerPage) }
    val indexed = project.getJSONArray("pages").objects().associateBy { it.getInt("page") }.toMutableMap()
    val fresh = mutableListOf<JSONObject>()
    val attempted = mutableSetOf<Int>()
    suspend fun read(numbers: Iterable<Int>) {
        if (!pdf.canSelectText) return
        for (page in numbers) {
            coroutineContext.ensureActive()
            if (page !in 1..pdf.pageCount || !attempted.add(page) || indexed[page]?.needsNativePdfIndex() == false) continue
            val next = runCatching { pdf.index(page) }.getOrNull() ?: continue
            fresh.add(next)
            val old = indexed[page]
            if (old == null || !old.missingNativeTextBounds()) indexed[page] = next
        }
    }
    val scanned = mutableSetOf<Int>()
    suspend fun recognize(number: Int): Boolean {
        if (!autoOcr || number !in 1..pdf.pageCount || !indexed[number].needsLocalOcr() || !scanned.add(number)) return false
        coroutineContext.ensureActive()
        val result = try {
            workspace.ocr.recognize(workspace, doc, number, force = false)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return false }
        val record = result.project.pageRecord(number) ?: return false
        indexed[number] = record
        return record.optString("status") == "ready"
    }

    val quote = branchQuote ?: parent?.optString("branchQuote")
    val previous = pdfReferenceHistory(parent, parentMessageId)
    val reference = if ((listOfNotNull(question, quote) + previous).any { it.any(Char::isDigit) })
        workspace.core.pdfReferences(question, quote = quote, previousQuestions = previous) else null
    val requested = reference?.getJSONArray("pages")?.let { array ->
        (0 until array.length()).mapNotNull { index ->
            array.optLong(index).takeIf { it in 1L..pdf.pageCount.toLong() }?.toInt()
        }
    }.orEmpty()
    read(requested + anchors + priorityPdfPages(pdf.pageCount, anchors.take(2)))
    for (number in (requested + anchors.take(2)).distinct()) recognize(number)
    if (reference?.optBoolean("numbered") == true) {
        fun lookup() = workspace.core.pdfReferences(reference.getString("query"), indexed.values, anchors.first())
        var plan = lookup()
        // Several statements can share one page. A distinct page count cannot
        // tell us whether any of the requested numbers still needs OCR.
        if (autoOcr && plan.getBoolean("unresolved")) {
            val nearby = nearbyStatementPages(pdf.pageCount, anchors.first())
                .filter { it !in scanned && indexed[it].needsLocalOcr() }.take(4)
            for (number in nearby) {
                if (recognize(number)) plan = lookup()
                if (!plan.getBoolean("unresolved")) break
            }
        }
        val located = plan.getJSONArray("statements")
        val continuations = List(located.length()) { located.getInt(it) + 1 }.filter { it <= pdf.pageCount }
        read(continuations)
        for (number in continuations) recognize(number)
    }
    return fresh
}

internal fun NativePdf.questionPageImage(page: Int, rotation: Int): QuestionImage {
    val size = size(page)
    val bounds = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
    val source = JSONObject().put("page", page).put("rect", bounds.pdfRect(size))
    return QuestionImage("第 ${page} 页.png", crop(PdfRange(page, "", listOf(bounds)), rotation), source)
}
