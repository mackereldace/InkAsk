package app.inkask.tablet

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OcrReviewTest {
    private fun source(legacy: Boolean = false): JSONObject {
        val letters = listOf("闭", "予", "空", "间", "Proof", "continues")
        val words = letters.mapIndexed { i, text ->
            JSONObject().put("text", text).put("rect", JSONArray(listOf(i * 10, 20, (i + 1) * 10, 32)))
                .apply { if (!legacy) put("line", if (i < 4) 0 else 1) }
        }
        val record = JSONObject().put("page", 150).put("source", "ocr").put("status", "ready")
            .put("words", JSONArray(words)).put("text", "闭予空间\nProof continues")
        return JSONObject().put("pages", JSONArray().put(record))
    }

    @Test fun correctingOneChineseGlyphKeepsTheHitBoxesAndRestoresThePriorAnalysis() {
        val project = source()
        fun page() = project.getJSONArray("pages").getJSONObject(0)
        page().put("analysis", JSONObject().put("version", 1))
        val original = JSONObject(page().toString())
        project.saveOcrReview(original, listOf("闭子空间", "Proof continues"))
        assertEquals("闭子空间\nProof continues", page().getString("text"))
        val words = page().getJSONArray("words").objects()
        assertEquals("子", words[1].getString("text"))
        assertEquals("[10,20,20,32]", words[1].getJSONArray("rect").toString())
        assertEquals(page().getString("text"), ocrSelectionText(words))
        assertFalse(page().has("analysis"))
        assertFalse(page().needsLocalOcr())
        assertEquals("闭予空间", page().ocrRows().first().original)
        project.useScannedPage(JSONObject(original.toString()).put("text", "新识别"), null)
        assertTrue(page().getString("text").startsWith("闭子空间"))
        project.saveOcrReview(JSONObject(page().toString()), page().ocrRows().map { it.original })
        assertEquals(original.getString("text"), page().getString("text"))
        assertEquals(original.getJSONArray("words").toString(), page().getJSONArray("words").toString())
        assertFalse(page().has("ocrOriginal"))
        assertEquals(1, page().getJSONObject("analysis").getInt("version"))
    }

    @Test fun insertedTextCanBeSelectedAndDeletionDoesNotMoveOtherWords() {
        for (replacement in listOf("闭子集空间", "闭空间", "紧闭予空间", "闭予空间中", "更正", "新😊词")) {
            val project = source()
            project.saveOcrReview(requireNotNull(project.pageRecord(150)), listOf(replacement, "Proof continues"))
            val updated = requireNotNull(project.pageRecord(150))
            val boxes = updated.getJSONArray("words").objects()
            assertEquals(replacement + "\nProof continues", ocrSelectionText(boxes))
            assertEquals("[50,20,60,32]", boxes.last().getJSONArray("rect").toString())
        }
    }

    @Test fun olderWordBoxesAreMatchedInReadingOrderAndStaleEditsAreRejected() {
        val project = source(legacy = true)
        val snapshot = JSONObject(project.pageRecord(150).toString())
        assertEquals(listOf(4, 2), snapshot.ocrRows().map { it.boxes.size })
        project.saveOcrReview(snapshot, listOf("闭子空间", "Proof continues"))
        assertTrue(runCatching { project.saveOcrReview(snapshot, listOf("错误", "Proof continues")) }.isFailure)
        assertEquals("闭子空间\nProof continues", project.pageRecord(150)?.getString("text"))
    }

    @Test fun selectionUsesActualLineBreaksSpacesAndNoSpacesInsideTheoremNumbers() {
        val words = arrayOf("命", "題", "2", ".", "4", ".", "1", "8EDIT", "next").map {
            JSONObject().put("text", it)
        }
        val text = "命題2.4.18 EDIT\n  next"
        assertEquals("命題2.4.18 EDIT", ocrSelectionText(text, words, 0..7))
        assertEquals("2.4.18 EDIT\n  next", ocrSelectionText(text, words, 2..8))
        assertEquals("2.4.1", ocrSelectionText(text, words, 2..6))
        assertEquals("2.4.18EDIT", ocrSelectionText("旧识别文字", words, 2..7))
    }
}
