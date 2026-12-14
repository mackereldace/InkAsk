package app.inkask.tablet

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfQuestionContextTest {
    @Test
    fun indexesNearTheCurrentPageBeforeEarlierPages() {
        assertEquals(listOf(152, 151, 153, 150, 154, 149, 155), priorityPdfPages(300, listOf(152)))
        assertEquals(listOf(1, 2, 3, 4, 5), priorityPdfPages(5, listOf(1, 3)))
    }

    @Test
    fun mergesNewTextWithoutReplacingCompletedOcr() {
        val ocr = page(151, "ocr", "ready", "扫描页的 OCR")
        val pending = page(150, "native", "pending", "")
        val project = JSONObject().put("pages", JSONArray(listOf(ocr, pending)))
        project.mergeNativePdfIndex(listOf(
            page(150, "native", "ready", "定理 2.4.15"),
            page(151, "native", "empty", ""),
            page(152, "native", "ready", "当前原文"),
        ))

        val pages = project.getJSONArray("pages").objects().associateBy { it.getInt("page") }
        assertEquals(setOf(150, 151, 152), pages.keys)
        assertEquals("定理 2.4.15", pages.getValue(150).getString("text"))
        assertEquals("扫描页的 OCR", pages.getValue(151).getString("text"))
    }

    @Test fun prefetchOnlyUsesUserTextLeadingToTheSelectedAnswer() {
        fun turn(id: String, role: String, content: String) = JSONObject()
            .put("id", id).put("role", role).put("content", content)
        val note = JSONObject().put("inheritedHistory", JSONArray(listOf(
            turn("old", "user", "定理 2.4.15"), turn("prev", "assistant", "9.9.9")
        ))).put("messages", JSONArray(listOf(
            turn("q1", "user", "为什么？"), turn("a1", "assistant", "第 100 页"),
            turn("q2", "user", "第 199 页"), turn("a2", "assistant", "第 200 页"),
        )))
        assertEquals(listOf("定理 2.4.15", "为什么？"), pdfReferenceHistory(note, "a1"))
        assertEquals(listOf("定理 2.4.15", "为什么？", "第 199 页"), pdfReferenceHistory(note, null))
        assertEquals(emptyList<String>(), pdfReferenceHistory(note, "deleted"))
    }

    private fun page(number: Int, source: String, status: String, text: String) =
        JSONObject().put("page", number).put("source", source).put("status", status)
            .put("text", text).put("words", JSONArray())

    @Test fun checksThePreviousTwoPagesFirstWhenLookingForANumberedStatement() {
        assertEquals(listOf(151, 150, 153, 149, 154, 155), nearbyStatementPages(200, 152))
        assertEquals(listOf(2, 3), nearbyStatementPages(3, 1))
        assertEquals(listOf(2, 1), nearbyStatementPages(3, 3))
        assertEquals(emptyList<Int>(), nearbyStatementPages(1, 1))
    }
}
