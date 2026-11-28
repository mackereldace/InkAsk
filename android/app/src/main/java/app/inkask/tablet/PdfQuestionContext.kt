package app.inkask.tablet

import android.graphics.RectF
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
        if (previous.optString("text") == page.optString("text")) {
            previous.currentPdfAnalysis()?.let { page.put("analysis", it) }
        }
        records.put(position, page)
    }
}

internal suspend fun preparePdfQuestionIndex(
    pdf: NativePdf, core: SharedReadingCore, project: JSONObject, question: String,
    selectedPages: List<Int>, parentNoteId: String?, readerPage: Int,
): List<JSONObject> {
    if (!pdf.canSelectText) return emptyList()
    val savedAnchor = parentNoteId?.let { id ->
        project.optJSONArray("notes").objects().firstOrNull { it.optString("id") == id }?.optJSONObject("anchor")
    }
    val anchors = selectedPages.ifEmpty {
        savedAnchor?.optJSONArray("fragments").objects().map { it.optInt("page") }.ifEmpty {
            listOf(savedAnchor?.optInt("page", readerPage) ?: readerPage)
        }
    }.filter { it in 1..pdf.pageCount }.ifEmpty { listOf(readerPage) }
    val indexed = project.getJSONArray("pages").objects().associateBy { it.getInt("page") }.toMutableMap()
    val fresh = mutableListOf<JSONObject>()
    val attempted = mutableSetOf<Int>()
    suspend fun read(numbers: Iterable<Int>) {
        for (page in numbers) {
            coroutineContext.ensureActive()
            if (page !in 1..pdf.pageCount || !attempted.add(page) || indexed[page]?.needsNativePdfIndex() == false) continue
            val next = runCatching { pdf.index(page) }.getOrNull() ?: continue
            fresh.add(next)
            val old = indexed[page]
            if (old == null || !old.missingNativeTextBounds()) indexed[page] = next
        }
    }

    val reference = if (question.any(Char::isDigit)) core.pdfReferences(question) else null
    reference?.getJSONArray("pages")?.let { array -> read(List(array.length()) { array.getInt(it) }) }
    read(priorityPdfPages(pdf.pageCount, anchors.take(2)))
    if (reference?.optBoolean("numbered") == true) {
        val plan = core.pdfReferences(question, indexed.values, anchors.first()).getJSONArray("statements")
        read((0 until plan.length()).flatMap { index ->
            val page = plan.getInt(index)
            listOf(page, page + 1)
        })
    }
    return fresh
}

internal fun NativePdf.questionPageImage(page: Int, rotation: Int): QuestionImage {
    val size = size(page)
    val bounds = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
    val source = JSONObject().put("page", page).put("rect", bounds.pdfRect(size))
    return QuestionImage("第 ${page} 页.png", crop(PdfRange(page, "", listOf(bounds)), rotation), source)
}
